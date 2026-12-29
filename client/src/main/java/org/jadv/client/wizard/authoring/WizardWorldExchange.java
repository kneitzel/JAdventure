package org.jadv.client.wizard.authoring;

import com.fasterxml.jackson.core.type.TypeReference;
import com.google.protobuf.Struct;
import com.google.protobuf.Value;
import de.jadventure.world.content.exchange.ContentPackage;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.LinkOption;
import java.nio.file.Path;
import java.util.Base64;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;
import java.util.concurrent.TimeUnit;
import java.util.function.BooleanSupplier;
import org.jadv.protocol.message.Game;

import static org.jadv.protocol.extension.Wizard.*;

/** Checked package bytes, ordered chunks and the local half of an explicitly requested world exchange. */
public final class WizardWorldExchange {
    private static final int MIB=1024*1024;
    private static final int FILE_LIMIT=4097;
    private static final int MEDIA_LIMIT=16*MIB;
    private static final int JSON_LIMIT=4*MIB;
    private static final int UPLOAD_LIMIT=4*MIB;
    private static final long PAYLOAD_LIMIT=132L*MIB;
    private static final int TIMEOUT_SECONDS=90;

    private WizardWorldExchange() {}

    /** Project and release packages are read without changing their source directories. */
    public static Upload load(Path input,Path basis,Path approvalsFile) throws IOException {
        var root=directory(input);
        var approvals=approvals(approvalsFile);
        if (basis==null) return upload(ContentPackage.snapshot(root,approvals));
        var base=ContentPackage.read(directory(basis));
        if (base.mode()!=ContentPackage.Mode.FULL) throw new IOException("Eine vollständige Ausgangsfassung wählen.");
        var temporary=Files.createTempDirectory("jadv-world-draft-");
        try {
            var candidate=temporary.resolve("candidate");
            ContentPackage.export(root,candidate,base.fingerprint(),Set.of(),approvals);
            return upload(ContentPackage.snapshot(candidate,approvals));
        } finally {
            delete(temporary);
        }
    }

    private static Path directory(Path input) throws IOException {
        var root=input.endsWith("Manifest.json") || input.endsWith("World.json")?input.getParent():input;
        if (root==null || !Files.isDirectory(root,LinkOption.NOFOLLOW_LINKS))
            throw new IOException("Projekt- oder Paketordner prüfen · "+input);
        return root;
    }

    private static Map<String,String> approvals(Path path) throws IOException {
        if (path==null) return Map.of();
        try (var input=Files.newInputStream(path,LinkOption.NOFOLLOW_LINKS)) {
            byte[] bytes=input.readNBytes(JSON_LIMIT+1);
            if (bytes.length>JSON_LIMIT) throw new IOException("Medienfreigaben sind zu groß.");
            Map<String,String> result=Game.JSON.readValue(bytes,new TypeReference<>() {});
            if (result==null || result.values().stream().anyMatch(value->value==null || !value.matches("[0-9a-f]{64}")))
                throw new IOException("Medienfreigaben müssen Pfade und genaue Prüfsummen enthalten.");
            return result;
        }
    }

    private static Upload upload(ContentPackage.Snapshot snapshot) throws IOException {
        var base=snapshot.edition().baseFingerprint();
        if (base==null) throw new IOException("Das Paket braucht die ursprüngliche Serverfassung als Basis.");
        var files=new TreeMap<String,String>();
        long length=0;
        for (var entry:snapshot.files().entrySet()) {
            byte[] bytes=entry.getValue();
            length+=4L*((bytes.length+2L)/3L)+entry.getKey().getBytes(StandardCharsets.UTF_8).length+6;
            if (length>UPLOAD_LIMIT) throw new IOException("Weltpaket ist für die Freigabe zu groß (höchstens 4 MiB Übertragungsdaten).");
            files.put(entry.getKey(),Base64.getEncoder().encodeToString(bytes));
        }
        byte[] encoded=Game.JSON.writeValueAsBytes(files);
        if (encoded.length>UPLOAD_LIMIT) throw new IOException("Weltpaket ist für die Freigabe zu groß (höchstens 4 MiB Übertragungsdaten).");
        return new Upload(base,encoded);
    }

    /** One encoded upload, including the immutable historical comparison base. */
    public record Upload(String base,byte[] data) {
        public String part(int start,int limit) {
            if (limit<4 || start<0 || start>=data.length) throw new IllegalArgumentException("Ungültiger Paketblock.");
            int end=Math.min(start+limit,data.length);
            while (end<data.length && (data[end]&0xc0)==0x80) end--;
            return new String(data,start,end-start,StandardCharsets.UTF_8);
        }
        public int size() { return data.length; }
    }

    static boolean flag(Struct record,String key) {
        var value=record.getFieldsMap().get(key);
        if (value==null || value.getKindCase()!=Value.KindCase.BOOL_VALUE) throw new IllegalArgumentException("Ungültiges Feld "+key);
        return value.getBoolValue();
    }

    static long deadline() { return System.nanoTime()+TimeUnit.SECONDS.toNanos(TIMEOUT_SECONDS); }

    /** Accumulated only within the exact authorised active edition, without using server paths as filesystem paths. */
    static final class Download {
        private final String key,base;
        private final int total;
        private final Map<String,byte[]> files=new LinkedHashMap<>();
        private String path,digest;
        private Parts parts;
        private long bytes;

        Download(Struct opening) throws IOException {
            key=text(opening,"key");
            base=text(opening,"base");
            total=index(opening,"files");
            if (key.isBlank() || !base.matches("[0-9a-f]{64}") || total<1 || total>FILE_LIMIT)
                throw new IOException("Unvollständige Exportbeschreibung.");
        }

        Struct request() { return data("mode","export","key",key,"file",files.size(),"offset",parts==null?0:parts.offset()); }
        boolean complete() { return files.size()==total; }
        int received() { return files.size(); }
        int total() { return total; }

        void accept(Struct response) throws IOException {
            if (!key.equals(text(response,"key")) || !base.equals(text(response,"base"))
                    || index(response,"file")!=files.size() || complete()) throw new IOException("Exportfassung oder Datei hat sich geändert.");
            var nextPath=text(response,"path");
            var nextDigest=text(response,"sha256");
            int size=index(response,"size");
            if (parts==null) {
                int limit=nextPath.startsWith("Assets/")?MEDIA_LIMIT:JSON_LIMIT;
                if (nextPath.isBlank() || files.containsKey(nextPath) || !nextDigest.matches("[0-9a-f]{64}")
                        || size==0 || size>limit || bytes+size>PAYLOAD_LIMIT)
                    throw new IOException("Ungültige oder zu große Datei im Export.");
                path=nextPath;
                digest=nextDigest;
                parts=new Parts(size,limit);
            }
            if (!path.equals(nextPath) || !digest.equals(nextDigest) || size!=parts.size)
                throw new IOException("Exportdatei wurde während der Übertragung geändert.");
            if (parts.accept(response)) {
                var payload=parts.bytes();
                if (!digest.equals(ContentPackage.checksum(payload))) throw new IOException("Prüfsumme der Exportdatei stimmt nicht.");
                files.put(path,payload);
                bytes+=payload.length;
                parts=null;
            }
        }

        Staged stage(Path destination) throws IOException {
            if (!complete()) throw new IOException("Der Export ist noch unvollständig.");
            var snapshot=ContentPackage.restore(files);
            if (!base.equals(snapshot.edition().fingerprint()) || snapshot.edition().mode()!=ContentPackage.Mode.FULL)
                throw new IOException("Das geprüfte Vollpaket entspricht einer anderen Fassung.");
            Path parent=destination.getParent();
            if (parent==null || Files.exists(destination,LinkOption.NOFOLLOW_LINKS))
                throw new IOException("Ein neues Zielverzeichnis in einem vorhandenen Ordner wählen.");
            var folder=Files.createTempDirectory(parent.toRealPath(),".jadv-export-");
            try {
                var edition=folder.resolve("edition");
                ContentPackage.materialize(snapshot,edition);
                return new Staged(folder,edition,destination);
            } catch (IOException | RuntimeException failure) {
                delete(folder);
                throw failure;
            }
        }
    }

    /** Exact response bytes that remain local and unlinked until the still authorised game thread publishes. */
    record Staged(Path folder,Path edition,Path destination) implements AutoCloseable {
        void publish(BooleanSupplier current) throws IOException {
            if (!current.getAsBoolean()) throw new IOException("Die Magierfreigabe wurde entzogen.");
            Files.move(edition,destination);
        }
        @Override public void close() { delete(folder); }
    }

    /** A freshly selected value is kept separate from the bounded summary shown in the conflict list. */
    static final class ConflictValue {
        final String key,id,side;
        private boolean present;
        private Parts parts;

        ConflictValue(String key,String id,String side) { this.key=key;this.id=id;this.side=side; }
        Struct request() { return data("mode","compare-value","key",key,"id",id,"side",side,"offset",parts==null?0:parts.offset()); }

        boolean accept(Struct response) throws IOException {
            if (!key.equals(text(response,"key")) || !id.equals(text(response,"id")) || !side.equals(text(response,"side")))
                throw new IOException("Konfliktwert gehört zu einer anderen Auswahl.");
            int size=index(response,"size");
            boolean exists=flag(response,"present");
            if (parts==null) {
                present=exists;
                if (present && size==0 || !present && size!=0) throw new IOException("Unvollständiger Konfliktwert.");
                parts=new Parts(size,JSON_LIMIT);
            }
            if (size!=parts.size || present!=exists) throw new IOException("Konfliktwert wurde während der Übertragung geändert.");
            return parts.accept(response);
        }

        String value() { return present?new String(parts.bytes(),StandardCharsets.UTF_8):"Feld fehlt"; }
    }

    private static final class Parts {
        private final int size;
        private final ByteArrayOutputStream buffer;

        Parts(int size,int limit) throws IOException {
            if (size<0 || size>limit) throw new IOException("Wert ist zu groß.");
            this.size=size;
            buffer=new ByteArrayOutputStream(Math.min(size,16_384));
        }
        int offset() { return buffer.size(); }
        byte[] bytes() { return buffer.toByteArray(); }

        boolean accept(Struct response) throws IOException {
            byte[] block=Base64.getDecoder().decode(text(response,"part"));
            if (index(response,"offset")!=offset() || block.length>16_384 || block.length>size-offset()
                    || block.length==0 && size!=0) throw new IOException("Ungültiger Teilblock.");
            buffer.writeBytes(block);
            var next=text(response,"next");
            if (offset()==size ? !next.isEmpty() : !Integer.toString(offset()).equals(next))
                throw new IOException("Teilblock fehlt oder ist nicht eindeutig.");
            return next.isEmpty();
        }
    }

    private static void delete(Path temporary) {
        try (var paths=Files.walk(temporary)) {
            for (var path:paths.sorted(Comparator.reverseOrder()).toList()) Files.deleteIfExists(path);
        } catch (IOException unavailable) { /* Scratch data is never adopted as a project. */ }
    }
}
