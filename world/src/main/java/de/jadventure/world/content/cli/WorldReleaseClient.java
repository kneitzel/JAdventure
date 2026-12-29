package de.jadventure.world.content.cli;

import com.fasterxml.jackson.core.type.TypeReference;
import com.google.protobuf.Struct;
import de.jadventure.world.content.WorldProject;
import de.jadventure.world.content.authoring.AuthoringBalance;
import de.jadventure.world.content.exchange.ContentPackage;
import java.io.Console;
import java.io.IOException;
import java.io.PrintStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Base64;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;
import java.util.UUID;
import java.util.concurrent.TimeUnit;
import org.jadv.protocol.codec.AccountPacket;
import org.jadv.protocol.codec.Roster;
import org.jadv.protocol.connection.AccountConnection;

import static org.jadv.protocol.extension.Wizard.data;
import static org.jadv.protocol.extension.Wizard.index;
import static org.jadv.protocol.extension.Wizard.rows;
import static org.jadv.protocol.extension.Wizard.text;

/** Interactive operator entry into the account world's private authoring channel. */
final class WorldReleaseClient {
    /** Maximum time to wait for the background report during one CLI command. */
    private static final long FIGHT_WAIT_NANOS=TimeUnit.MINUTES.toNanos(2);

    /** Utility class. */
    private WorldReleaseClient() {}

    /**
     * @param args world-content release command line
     * @param terminal interactive terminal for password entry and confirmation
     * @param out operation results
     * @param err diagnostics
     * @return command exit status
     */
    static int run(String[] args, Console terminal, PrintStream out, PrintStream err) {
        if (!validInvocation(args)) {
            err.println("Usage: world-content release ADDRESS LOGIN CHARACTER status");
            err.println("       world-content release ADDRESS LOGIN CHARACTER publish PACKAGE [--media=APPROVALS]");
            err.println("       world-content release ADDRESS LOGIN CHARACTER preview-fights PACKAGE [--media=APPROVALS]");
            err.println("       world-content release ADDRESS LOGIN CHARACTER preview-items PACKAGE FILE [--media=APPROVALS]");
            err.println("       world-content release ADDRESS LOGIN CHARACTER rollback REVISION");
            err.println("       world-content release ADDRESS LOGIN CHARACTER corrections FILE");
            return 2;
        }
        if (terminal==null) {
            err.println("Weltfreigaben benötigen ein interaktives Terminal.");
            return 2;
        }
        try {
            var address = AccountConnection.endpoint(args[1]);
            var candidate = packageOperation(args[4]) ? candidate(args) : null;
            try (var connection = new AccountConnection(address)) {
                try {
                    open(connection,terminal,args[2],args[3]);
                    execute(connection,terminal,out,args[4],candidate,argument(args));
                } finally {
                    logout(connection);
                }
            }
            return 0;
        } catch (IOException | IllegalArgumentException | IllegalStateException failure) {
            err.println(failure.getMessage());
            return 1;
        } catch (java.util.concurrent.CompletionException unavailable) {
            err.println("Verbindung zum Kontoserver fehlgeschlagen.");
            return 1;
        }
    }

    /**
     * @param args full command line
     * @return whether the invocation provides exactly the supported arguments
     */
    private static boolean validInvocation(String[] args) {
        if (args.length<5) return false;
        return switch (args[4]) {
            case "status" -> args.length==5;
            case "rollback", "corrections" -> args.length==6;
            case "publish", "preview-fights" -> hasPackageArgs(args,6);
            case "preview-items" -> hasPackageArgs(args,7);
            default -> false;
        };
    }

    private static boolean hasPackageArgs(String[] args,int mediaIndex) {
        return args.length==mediaIndex || args.length==mediaIndex+1 && args[mediaIndex].startsWith("--media=")
                && args[mediaIndex].length()>"--media=".length();
    }

    private static String argument(String[] args) {
        if (args[4].equals("preview-items")) return args[6];
        return args.length>5?args[5]:"";
    }

    /** @param operation CLI action @return whether the action uploads a saved candidate */
    private static boolean packageOperation(String operation) {
        return "publish".equals(operation) || "preview-fights".equals(operation) || "preview-items".equals(operation);
    }

    /**
     * @param args package invocation with a local package directory and optional approval file
     * @return verified local candidate bytes
     * @throws IOException if the package or approval input is invalid
     */
    private static ContentPackage.Snapshot candidate(String[] args) throws IOException {
        int mediaIndex=args[4].equals("preview-items")?7:6;
        Map<String,String> approved = args.length==mediaIndex?Map.of():
                WorldProject.JSON.readValue(Files.readString(Path.of(args[mediaIndex].substring("--media=".length()))),
                        new TypeReference<Map<String,String>>() {});
        if (approved==null) throw new IOException("Medienfreigaben müssen ein JSON-Objekt sein.");
        var snapshot = ContentPackage.snapshot(Path.of(args[5]),approved);
        if (snapshot.edition().mode()!=ContentPackage.Mode.FULL || snapshot.edition().baseFingerprint()==null)
            throw new IOException("Für die Freigabe ist ein Vollpaket mit bestätigter Ausgangsfassung erforderlich.");
        return snapshot;
    }

    /**
     * @param connection actual account connection
     * @param terminal console where password input is hidden
     * @param login operator login
     * @param selector existing character name or UUID
     * @throws IOException on refused account access, entry or wizard mode
     */
    private static void open(AccountConnection connection, Console terminal, String login, String selector)
            throws IOException {
        expect(connection.send("hello"),"ready");
        char[] password = terminal.readPassword("Passwort für %s: ",login);
        if (password==null) throw new IOException("Anmeldung abgebrochen.");
        try {
            var result = expect(connection.send("login",login,new String(password),"",""),"account");
            if (!result.wizard() || result.change()) throw new IOException("Aktives Magierrecht erforderlich.");
        } finally {
            Arrays.fill(password,'\0');
        }
        var roster = expect(connection.send("roster"),"roster").roster();
        var hero = roster.heroes().stream()
                .filter(row -> row.name().equals(selector) || row.id().toString().equals(selector))
                .findFirst().orElseThrow(() -> new IOException("Angegebene Spielfigur fehlt im Konto."));
        if (hero.vocation().isEmpty()) throw new IOException("Zuerst im Spiel eine Klasse für die Spielfigur wählen.");
        expect(connection.send("enter",Roster.command("","",hero.id()).choose(hero.vocation())),"roster");
        expect(connection.wizard(data("action","enable")),"wizard");
    }

    /** @param connection authorised wizard already in the level @param destination new local file
     * @param out operation output @throws IOException if a page or the local destination is unavailable */
    private static void corrections(AccountConnection connection,Path destination,PrintStream out) throws IOException {
        var request=data("action","corrections-hourly");
        var result=WorldProject.JSON.createObjectNode();
        var hours=result.putArray("hours");
        var cells=result.putArray("cells");
        String key=null;
        while (true) {
            var page=expect(connection.wizard(request),"wizard").special();
            if (page==null || !"corrections-hourly".equals(text(page,"action")))
                throw new IOException("Antwort zum Korrekturexport fehlt.");
            if (key==null) {
                key=UUID.fromString(text(page,"key")).toString();
                result.put("level",UUID.fromString(text(page,"level")).toString());
                for (var entry:rows(page,"hours")) appendCorrection(hours,entry,false);
            } else if (!key.equals(text(page,"key")) || !result.path("level").asText().equals(text(page,"level"))) {
                throw new IOException("Korrekturexport gehört nicht mehr zum selben Besuch.");
            }
            for (var row:rows(page,"cells")) appendCorrection(cells,row,true);
            if (cells.size()>200_000) throw new IOException("Korrekturexport ist zu groß.");
            String next=text(page,"next");
            if (next.isEmpty()) break;
            if (Integer.parseInt(next)!=cells.size()) throw new IOException("Lückenhafter Korrekturexport.");
            request=data("action","corrections-hourly","key",key,"offset",cells.size());
        }
        var bytes=WorldProject.JSON.writerWithDefaultPrettyPrinter().writeValueAsBytes(result);
        if (bytes.length>16L*1024*1024) throw new IOException("Korrekturexport ist zu groß.");
        Files.write(destination,bytes,java.nio.file.StandardOpenOption.CREATE_NEW,java.nio.file.StandardOpenOption.WRITE);
        out.println("Korrekturbericht gespeichert · "+cells.size()+" Zellen · "+hours.size()+" Stunden");
    }

    private static void appendCorrection(com.fasterxml.jackson.databind.node.ArrayNode result,Struct row,boolean cell)
            throws IOException {
        var entry=result.addObject();
        for (String field:cell?List.of("hour","x","y","count","actors"):List.of("hour","count","actors")) {
            double value=org.jadv.protocol.extension.Wizard.number(row,field);
            if (!Double.isFinite(value) || value<0 || value>9_007_199_254_740_991L || value!=Math.rint(value))
                throw new IOException("Ungültige Korrekturzahl im Serverbericht.");
            entry.put(field,(long)value);
        }
    }

    /**
     * @param connection active wizard connection
     * @param terminal confirmation terminal
     * @param out diagnostics and result output
     * @param operation status, publish, fight preview, correction export or rollback
     * @param candidate checked local import for package operations
     * @param argument rollback revision or correction export destination
     * @throws IOException if the exchange fails
     */
    private static void execute(AccountConnection connection, Console terminal, PrintStream out, String operation,
                                ContentPackage.Snapshot candidate, String argument) throws IOException {
        if (operation.equals("corrections")) {
            corrections(connection,Path.of(argument),out);
            return;
        }
        var overview = action(connection,"status","offset",0);
        out.printf("Aktive Weltrevision %s · %s%n",text(overview,"revision"),text(overview,"base"));
        if (operation.equals("status")) {
            for (var page = overview;;) {
                for (var group : rows(page,"rows")) {
                    String effective = text(group,"effectiveRevision");
                    out.printf("%s · %s · %s%s · %s%n",text(group,"release"),text(group,"status"),
                            text(group,"point"),effective.isEmpty()?"":" · Weltrevision "+effective,
                            text(group,"reason"));
                }
                String next = text(page,"next");
                if (next.isEmpty()) return;
                page = action(connection,"status","offset",Integer.parseInt(next));
                if (!text(overview,"base").equals(text(page,"base")))
                    throw new IOException("Aktive Weltfassung hat sich geändert. Status erneut abfragen.");
            }
        }
        boolean fightsOnly=operation.equals("preview-fights");
        Struct preview = packageOperation(operation) ? upload(connection,candidate,text(overview,"base"),fightsOnly)
                : action(connection,"rollback","revision",argument,"base",text(overview,"base"));
        String key = text(preview,"preview");
        out.println("Vorschau · " + text(preview,"fingerprint"));
        if (operation.equals("preview-items")) {
            try { exportStock(connection,preview,candidate,Path.of(argument),out); }
            finally { action(connection,"discard"); }
            return;
        }
        if (fightsOnly) {
            if (!preview.containsFields("fightState"))
                throw new IOException("Dieser Server bietet keine Kampfberichte an.");
            fightReport(connection,preview,out);
            action(connection,"discard");
            return;
        }
        for (var page = preview;;) {
            for (var change : rows(page,"rows")) {
                out.printf("%s · %s · %s · %s%n",text(change,"point"),text(change,"change"),
                        text(change,"id"),text(change,"path"));
            }
            String next = text(page,"next");
            if (next.isEmpty()) break;
            page = action(connection,"preview-page","preview",key,"offset",Integer.parseInt(next));
        }
        if (preview.containsFields("itemTotal") && index(preview,"itemTotal")>0) itemImpact(connection,key,out);
        String fightState=preview.containsFields("fightState")?text(preview,"fightState"):"";
        if (!fightState.isEmpty() && !"SKIPPED".equals(fightState)) fightReport(connection,preview,out);
        else if (preview.containsFields("yieldTotal") && index(preview,"yieldTotal")>0) huntingYields(connection,key,out);
        boolean removes = index(preview,"removals")>0;
        if (!"freigeben".equals(terminal.readLine("Vorschau bestätigen (freigeben): "))
                || removes && !"entfernen".equals(terminal.readLine("Vorgeschlagene Definitionen entfernen (entfernen): "))) {
            action(connection,"discard");
            out.println("Vorschau verworfen.");
            return;
        }
        var result = action(connection,"confirm","preview",key,"base",text(preview,"base"),"remove",removes);
        out.printf("Freigabe %s bestätigt.%n",text(result,"release"));
    }

    /**
     * @param connection active wizard connection
     * @param candidate checked local package
     * @param base displayed active fingerprint
     * @param forceFights whether a standalone report was requested
     * @return complete review token and first page
     * @throws IOException if the base, size or transfer differs from the accepted scope
     */
    private static Struct upload(AccountConnection connection, ContentPackage.Snapshot candidate, String base,
                                 boolean forceFights) throws IOException {
        if (!base.equals(candidate.edition().baseFingerprint()))
            throw new IOException("Ausgangsfassung des Pakets ist nicht aktiv.");
        var begin = action(connection,"begin","base",base);
        int limit = index(begin,"limit");
        int partLimit = Math.min(3000,index(begin,"partLimit"));
        String transfer = text(begin,"transfer");
        if (partLimit<4) throw new IOException("Server meldet eine ungültige Blockgröße.");
        var files = new TreeMap<String,String>();
        long total=0;
        for (var entry : candidate.files().entrySet()) {
            var bytes=entry.getValue();
            total+=4L*((bytes.length+2L)/3L);
            if (total>limit) throw new IOException("Weltpaket ist für die Freigabe zu groß.");
            files.put(entry.getKey(),Base64.getEncoder().encodeToString(bytes));
        }
        byte[] payload = WorldProject.JSON.writeValueAsBytes(files);
        if (payload.length>limit) throw new IOException("Weltpaket ist für die Freigabe zu groß.");
        for (int start=0; start<payload.length;) {
            int end=Math.min(start+partLimit,payload.length);
            while (end<payload.length && (payload[end]&0xc0)==0x80) end--;
            var part=new String(payload,start,end-start,StandardCharsets.UTF_8);
            var result=action(connection,"part","transfer",transfer,"offset",start,"part",part);
            if (end!=index(result,"offset")) throw new IOException("Server meldet eine andere Blockposition.");
            start=end;
        }
        return forceFights ? action(connection,"preview","transfer",transfer,"fights",true)
                : action(connection,"preview","transfer",transfer);
    }

    /** Exports only aggregate stock from a checked preview. The caller always discards its proposal. */
    private static void exportStock(AccountConnection connection,Struct preview,ContentPackage.Snapshot candidate,
                                    Path file,PrintStream out) throws IOException {
        var edition=candidate.edition();
        String key=text(preview,"preview"), base=text(preview,"base"), fingerprint=text(preview,"fingerprint");
        if (!edition.baseFingerprint().equals(base) || !edition.fingerprint().equals(fingerprint)
                || !preview.containsFields("itemTotal"))
            throw new IOException("Keine Bestandsvorschau zu dieser Paketfassung verfügbar.");
        int total=index(preview,"itemTotal");
        if (total<0 || total>20) throw new IOException("Ungültige Gesamtzahl der Bestandsvorschau.");
        var values=new ArrayList<Struct>();
        while (values.size()<total) {
            var page=action(connection,"preview-items","preview",key,"offset",values.size());
            var entries=rows(page,"rows");
            values.addAll(entries);
            if (entries.isEmpty() || values.size()>total || !text(page,"mode").equals("preview-items")
                    || !text(page,"next").equals(values.size()==total?"":Integer.toString(values.size())))
                throw new IOException("Unvollständige Bestandsvorschau.");
        }
        var result=AuthoringBalance.stock(edition.world(),AuthoringBalance.projectStamp(candidate),base,fingerprint,values);
        Files.writeString(file,WorldProject.JSON.writerWithDefaultPrettyPrinter().writeValueAsString(result)+"\n",
                java.nio.file.StandardOpenOption.CREATE_NEW,java.nio.file.StandardOpenOption.WRITE);
        out.println("Bestandsvorschau gespeichert: "+file);
    }

    /** @param connection authorised wizard @param preview bound preview key @param out private terminal
     * @throws IOException if a page can no longer be fetched */
    private static void itemImpact(AccountConnection connection,String preview,PrintStream out) throws IOException {
        out.println("Gegenstände zum Neustart · aktueller Bestand · fehlende Punktverteilungen bleiben offen");
        for (String offset="0";!offset.isEmpty();) {
            var page=action(connection,"preview-items","preview",preview,"offset",Integer.parseInt(offset));
            for (var entry:rows(page,"rows")) switch (text(entry,"kind")) {
                case "stock" -> out.printf("%s · bewertet %s · ohne Punktdaten %s · verändert %s%n",
                        text(entry,"place"),text(entry,"rated"),text(entry,"missing"),text(entry,"changed"));
                case "class" -> out.printf("%s · geänderte Effekte an %s Stücken%n",
                        text(entry,"class"),text(entry,"changed"));
                case "reference" -> out.printf("Blockchance · %s Punkte · bisher %s · künftig %s Prozentpunkte%n",
                        text(entry,"points"),available(text(entry,"before")),available(text(entry,"after")));
                default -> throw new IOException("Unbekannte Zeile der Bestandsvorschau.");
            }
            offset=text(page,"next");
        }
    }

    /** @param value computed reference (empty if unavailable) @return display label for a known or unrated example */
    private static String available(String value) { return value.isEmpty()?"keine Bewertung":value; }

    /** @param connection authorised wizard @param preview bound preview key @param out private terminal
     * @throws IOException if a page can no longer be fetched */
    private static void huntingYields(AccountConnection connection,String preview,PrintStream out) throws IOException {
        out.println("Jagdbeute · Kupfer je Figur und Sieg sowie je Stunde bei Grund- und Mindestwartezeit");
        for (String offset="0";!offset.isEmpty();) {
            var page=action(connection,"preview-yields","preview",preview,"offset",Integer.parseInt(offset));
            for (var entry:rows(page,"rows")) huntingYield(entry,out);
            offset=text(page,"next");
        }
    }

    /** @param entry projected yield by class and placement @param out private terminal */
    private static void huntingYield(Struct entry,PrintStream out) {
        var levels=rows(entry,"levels").stream().map(row->Integer.toString(index(row,"level"))).toList();
        var base=text(entry,"baseCopperPerHour");
        var minimum=text(entry,"minCopperPerHour");
        out.printf("%s · %s · %s · Stufen %s · Erwartet %s · Obergrenze %s · Kupfer je Stunde bei Grundzeit %s / Mindestzeit %s%n",
                text(entry,"level"),text(entry,"placement"),text(entry,"class"),String.join(",",levels),
                text(entry,"expected"),text(entry,"ceiling"),base.isEmpty()?"–":base,minimum.isEmpty()?"–":minimum);
    }

    /** @param connection authorised wizard @param preview immutable proposal token and base @param out private terminal
     * @throws IOException on an unavailable, stale or blocking report */
    private static void fightReport(AccountConnection connection,Struct preview,PrintStream out) throws IOException {
        long start=System.nanoTime();
        var page=fightPage(connection,preview,0);
        if ("PENDING".equals(text(page,"fightState"))) out.println("Die Kampfprüfung läuft …");
        while ("PENDING".equals(text(page,"fightState"))) {
            if (System.nanoTime()-start>=FIGHT_WAIT_NANOS)
                throw new IOException("Kampfprüfung noch ausstehend. Die Vorschau später erneut anfordern.");
            try { Thread.sleep(250); }
            catch (InterruptedException stopped) {
                Thread.currentThread().interrupt();
                throw new IOException("Kampfprüfung abgebrochen.",stopped);
            }
            page=fightPage(connection,preview,0);
        }
        String state=text(page,"fightState");
        if (!"READY".equals(state) && !"FAILED".equals(state))
            throw new IOException("Für diese Vorschau liegt kein Kampfbericht vor.");
        String message=text(page,"fightMessage");
        if (!message.isBlank()) out.println(message);
        int total=index(page,"fightTotal");
        int offset=0;
        for (;;) {
            if (!state.equals(text(page,"fightState")) || total!=index(page,"fightTotal"))
                throw new IOException("Der Kampfbericht hat sich beim Lesen geändert.");
            var entries=rows(page,"rows");
            int end=offset+entries.size();
            String next=text(page,"next");
            if (end>total || next.isEmpty() && end!=total
                    || !next.isEmpty() && (end==offset || end==total || !Integer.toString(end).equals(next)))
                throw new IOException("Der Kampfbericht enthält eine ungültige Seite.");
            for (var entry:entries) fightRow(entry,out);
            if (next.isEmpty()) break;
            offset=end;
            page=fightPage(connection,preview,offset);
        }
        if ("FAILED".equals(state)) throw new IOException("Die Kampfprüfung sperrt diese Vorschau.");
    }

    /** @param connection authorised wizard @param preview immutable proposal @param offset report row to read
     * @return matching response page @throws IOException if the page is no longer available */
    private static Struct fightPage(AccountConnection connection,Struct preview,int offset) throws IOException {
        String key=text(preview,"preview");
        var page=action(connection,"preview-fights","preview",key,"offset",offset);
        if (!"preview-fights".equals(text(page,"mode")) || !key.equals(text(page,"preview"))
                || !text(preview,"base").equals(text(page,"base")))
            throw new IOException("Der Kampfbericht gehört zu einer anderen Vorschau.");
        return page;
    }

    /** @param entry one fight, finding or earnings row @param out private terminal
     * @throws IOException if the row cannot be presented by this CLI */
    private static void fightRow(Struct entry,PrintStream out) throws IOException {
        switch (text(entry,"kind")) {
            case "summary" -> out.printf("Kampfbericht für %s · %d Läufe · %d ms je Schritt · %d Warnungen%n",
                    text(entry,"fingerprint"),index(entry,"runs"),index(entry,"stepMillis"),index(entry,"warnings"));
            case "case" -> out.printf("%s · %s · %s gegen %s · Seeds %s · %d Siege, %d Niederlagen und %d Zeitlimits aus %d Läufen%s%n"
                            + "  Dauer %s–%s s (Median %s s) · Lebensverlust %s–%s %% · Restleben %s LP%s%n",
                    text(entry,"scenario"),fightMode(text(entry,"mode")),text(entry,"classes"),text(entry,"opponents"),
                    text(entry,"seeds"),index(entry,"wins"),index(entry,"losses"),index(entry,"timeouts"),index(entry,"runs"),
                    entry.containsFields("winPercent") ? " · Siegquote "+text(entry,"winPercent")+" %" : "",
                    text(entry,"minSeconds"),text(entry,"maxSeconds"),text(entry,"medianSeconds"),
                    text(entry,"minLifeLossPercent"),text(entry,"maxLifeLossPercent"),text(entry,"remainingLife"),
                    "PACK".equals(text(entry,"mode")) && entry.containsFields("recruited")
                            ? " · direkte Helfer höchstens "+index(entry,"recruited") : "");
            case "finding" -> out.printf("%s · %s · %s%n", "WARN".equals(text(entry,"severity")) ? "Warnung" : "Sperre",
                    text(entry,"scenario"),text(entry,"message"));
            case "yield" -> huntingYield(entry,out);
            default -> throw new IOException("Unbekannte Zeile im Kampfbericht.");
        }
    }

    /** @param mode scenario family @return display label in the operator terminal */
    private static String fightMode(String mode) {
        return switch (mode) {
            case "REFERENCE" -> "Referenzausrüstung";
            case "STARTER" -> "Startausrüstung";
            case "PACK" -> "Rudel";
            case "GROUP" -> "Gruppe";
            default -> mode;
        };
    }

    /**
     * @param connection active wizard connection
     * @param mode command of the authoring exchange
     * @param fields alternating wire keys and values
     * @return checked wizard reply
     * @throws IOException on refusal or transport failure
     */
    private static Struct action(AccountConnection connection, String mode, Object... fields) throws IOException {
        var request=new ArrayList<>(List.of((Object)"action","world-release","mode",mode));
        request.addAll(List.of(fields));
        var result=expect(connection.wizard(data(request.toArray())),"wizard").special();
        if (result==null) throw new IOException("Antwort zur Weltfreigabe fehlt.");
        if ("error".equals(text(result,"mode"))) throw new IOException(text(result,"message"));
        return result;
    }

    /**
     * @param reply correlated wire packet
     * @param operation expected successful result kind
     * @return checked packet
     * @throws IOException on refusal or unexpected response
     */
    private static AccountPacket expect(AccountPacket reply, String operation) throws IOException {
        if (!operation.equals(reply.operation()))
            throw new IOException(reply.message().isBlank() ? "Unerwartete Antwort des Kontoservers." : reply.message());
        return reply;
    }

    /**
     * @param connection account connection on which we hold a character
     */
    private static void logout(AccountConnection connection) {
        try {
            connection.send("logout");
        } catch (IOException | RuntimeException closed) {
            // The account server already handles transport loss and expires that visit.
        }
    }
}
