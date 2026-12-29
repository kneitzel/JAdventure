package org.jadv.client.wizard.authoring;

import com.google.protobuf.Struct;
import com.google.protobuf.Value;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionException;
import java.util.function.BooleanSupplier;
import org.jadv.protocol.codec.AccountPacket;

import static org.jadv.protocol.extension.Wizard.*;

/** One ordinary world release workflow, bound to the exact wizard visit and authority epoch. */
public final class WizardWorldSession implements AutoCloseable {
    enum Section {
        CHANGES("Änderungen","changes","changeTotal"), CONFLICTS("Konflikte","conflicts","conflictTotal"),
        REMOVALS("Entfernungen","removals","removalTotal"), PROBLEMS("Prüfprobleme","problems","problemTotal");
        final String label,key,total;
        Section(String label,String key,String total) { this.label=label;this.key=key;this.total=total; }
    }

    enum Detail {
        CHANGES("Aktivierungsgruppen","preview-page"), DEPENDENCIES("Abhängigkeiten","preview-dependencies"),
        FIGHTS("Kampfprüfung","preview-fights"), YIELDS("Ertrag","preview-yields"), ITEMS("Bestand","preview-items");
        final String label,mode;
        Detail(String label,String mode) { this.label=label;this.mode=mode; }
    }

    public record Page(List<Struct> rows,int offset,String next) {
        private static final Page EMPTY=new Page(List.of(),0,"");
        int nextOffset() { return next.isEmpty()?-1:Integer.parseInt(next); }
    }
    public record Comparison(String key,String base,String active,int conflicts,int unresolved,int removals,int changes,int problems) {}
    record Preview(String key,String base,String fingerprint,int total,int removals,int yieldTotal,int itemTotal,
                   String fightState,int fightTotal,String fightMessage) {
        boolean ready() { return "READY".equals(fightState) || "SKIPPED".equals(fightState); }
    }
    public record Conflict(String id,String side,String value) {}
    record Group(String release,int group) {}
    private record Request(Struct body,String mode,CompletableFuture<AccountPacket> response,long deadline) {}
    private enum FileOperation { READ, EXPORT }

    private final StudioWorkbench.Wire wire;
    private final BooleanSupplier current;
    private final Set<String> removals=new LinkedHashSet<>();
    private volatile boolean closed;
    private Request pending;
    private boolean confirmNeedsStatus;
    private CompletableFuture<?> file;
    private FileOperation fileOperation;
    private WizardWorldExchange.Download download;
    private Path exportDestination;
    private WizardWorldExchange.Upload upload;
    private String transfer;
    private int uploadOffset,partLimit;
    private WizardWorldExchange.ConflictValue requestedValue;
    private Comparison comparison;
    private Preview preview;
    private Conflict value;
    private String active="",revision="",notice="",selectedConflict="";
    private Section section=Section.CHANGES;
    private Detail detail=Detail.CHANGES;
    private Group group=new Group("0",0);
    private String dependencyDefinition="";
    private Page comparePage=Page.EMPTY,previewPage=Page.EMPTY,history=Page.EMPTY,definitions=Page.EMPTY;
    private long stamp;

    public WizardWorldSession(StudioWorkbench.Wire wire,BooleanSupplier current) {
        this.wire=wire;
        this.current=current;
    }

    long stamp() { return stamp; }
    public boolean busy() { return pending!=null || file!=null; }
    boolean confirming() { return pending!=null && pending.mode.equals("confirm"); }
    public boolean canConfirm() { return preview!=null && preview.ready() && !confirmNeedsStatus; }
    boolean dirty() { return busy() || comparison!=null || preview!=null; }
    String active() { return active; }
    String revision() { return revision; }
    public String notice() { return notice; }
    public Comparison comparison() { return comparison; }
    public Preview preview() { return preview; }
    public Conflict value() { return value; }
    Section section() { return section; }
    Detail detail() { return detail; }
    public Page comparePage() { return comparePage; }
    Page previewPage() { return previewPage; }
    public Page history() { return history; }
    public Page definitions() { return definitions; }
    Group group() { return group; }
    String dependencyDefinition() { return dependencyDefinition; }
    String selectedConflict() { return selectedConflict; }
    boolean removed(String id) { return removals.contains(id); }
    int removalCount() { return removals.size(); }
    public int choicesOutstanding() { return comparison==null?0:comparison.unresolved; }

    void message(String value) {
        String next=value==null?"":value;
        if (!notice.equals(next)) {
            notice=next;
            stamp++;
        }
    }

    public void open() { history(0); }

    void export(Path destination) {
        if (!available()) return;
        clearDraft();
        exportDestination=destination;
        send(data("mode","export"),"Exportbeschreibung wird geladen …");
    }

    void read(Path source,Path basis,Path approvals) {
        if (!available()) return;
        clearDraft();
        fileOperation=FileOperation.READ;
        file=CompletableFuture.supplyAsync(()->{
            try { return WizardWorldExchange.load(source,basis,approvals); }
            catch (IOException failure) { throw new CompletionException(failure); }
        },Thread::startVirtualThread);
        message("Gespeicherten Entwurf und Medien prüfen …");
    }

    void compare(Section target,int offset) {
        if (!available() || comparison==null || offset<0) return;
        if (section!=target) {
            section=target;
            comparePage=Page.EMPTY;
            selectConflict("");
        }
        send(data("mode","compare-page","key",comparison.key,"section",section.key,"offset",offset),"Abgleichseite laden …");
    }

    void selectConflict(String id) {
        if (!id.equals(selectedConflict)) {
            selectedConflict=id;
            value=null;
            stamp++;
        }
    }

    void choice(String id,String choice) {
        if (!available() || comparison==null || !validConflict(id) || !List.of("base","current","incoming").contains(choice)) return;
        send(data("mode","compare-choice","key",comparison.key,"id",id,"choice",choice),"Entscheidung prüfen …");
    }

    void value(String id,String side) {
        if (!available() || comparison==null || !validConflict(id) || !List.of("base","current","incoming").contains(side)) return;
        value=null;
        requestedValue=new WizardWorldExchange.ConflictValue(comparison.key,id,side);
        send(requestedValue.request(),"Genauen Konfliktwert laden …");
    }

    void remove(String id) {
        if (!available() || comparison==null || section!=Section.REMOVALS || !onPage(id)) return;
        UUID.fromString(id);
        if (!removals.add(id)) removals.remove(id);
        stamp++;
    }

    private boolean validConflict(String id) {
        return section==Section.CONFLICTS && selectedConflict.equals(id) && onPage(id);
    }
    private boolean onPage(String id) { return comparePage.rows.stream().anyMatch(row->text(row,"id").equals(id)); }

    void apply() {
        if (!available() || comparison==null || choicesOutstanding()!=0) return;
        var selected=removals.stream().map(id->data("id",id)).toList();
        send(data("mode","compare-apply","key",comparison.key,"removals",selected),"Gewählten Entwurf als vollständige Freigabe prüfen …");
    }

    void preview(Detail target,int offset) {
        if (!available() || preview==null || offset<0) return;
        if (detail!=target) {
            detail=target;
            previewPage=Page.EMPTY;
        }
        send(data("mode",detail.mode,"preview",preview.key,"offset",offset),"Freigabevorschau aktualisieren …");
    }

    void confirm(String key,String base,boolean remove) {
        if (!available() || !canConfirm() || !preview.key.equals(key) || !preview.base.equals(base)
                || preview.removals>0 && !remove) return;
        send(data("mode","confirm","preview",key,"base",base,"remove",remove),"Freigabebeschluss wird gebucht …");
    }

    void rollback(String target) {
        if (!available() || active.isEmpty() || !target.matches("[1-9][0-9]{0,18}")) return;
        try { Long.parseLong(target); }
        catch (NumberFormatException invalid) { message("Ungültige Weltrevision.");return; }
        clearDraft();
        send(data("mode","rollback","revision",target,"base",active),"Historische Fassung als neue Vorschau prüfen …");
    }

    void history(int offset) {
        if (available() && offset>=0) send(data("mode","status","offset",offset),"Weltstatus wird geladen …");
    }

    void definitions(Group selected,int offset) {
        if (!available() || active.isEmpty() || offset<0) return;
        if (!group.equals(selected) || !dependencyDefinition.isEmpty()) {
            group=selected;
            dependencyDefinition="";
            definitions=Page.EMPTY;
        }
        send(data("mode","status-definitions","base",active,"release",group.release,"group",group.group,"offset",offset),
                "Definitionen und Abhängigkeiten lesen …");
    }

    void definitionDependencies(String id,int offset) {
        if (!available() || active.isEmpty() || offset<0) return;
        UUID.fromString(id);
        if (!dependencyDefinition.equals(id)) definitions=Page.EMPTY;
        dependencyDefinition=id;
        send(data("mode","status-definitions","base",active,"release",group.release,"group",group.group,
                "definition",id,"offset",offset),"Alle Abhängigkeiten der Definition lesen …");
    }

    void discard() {
        if (!available()) return;
        clearDraft();
        send(data("mode","discard"),"Serverentwurf verwerfen …");
    }

    private void send(Struct body,String status) {
        if (!available()) return;
        var envelope=body.toBuilder().putFields("action",Value.newBuilder().setStringValue("world-release").build()).build();
        try {
            var response=wire.send(envelope);
            if (response==null) close();
            else {
                pending=new Request(envelope,text(body,"mode"),response,WizardWorldExchange.deadline());
                message(status);
            }
        } catch (IOException failure) {
            fail("Auftrag nicht bestätigt. Status der Freigaben prüfen.");
        }
    }

    private boolean available() { return !closed && current.getAsBoolean() && !busy(); }

    void tick() {
        if (closed) return;
        if (!current.getAsBoolean()) { close();return; }
        try {
            if (file!=null && file.isDone()) completeFile();
            if (pending==null) return;
            if (!pending.response.isDone()) {
                if (System.nanoTime()>=pending.deadline) fail("Serverantwort fehlt. Aktuellen Status prüfen.");
                return;
            }
            var request=pending;
            pending=null;
            var answer=request.response.join();
            if (!current.getAsBoolean()) { close();return; }
            if ("error".equals(answer.operation())) {
                if (request.mode.equals("confirm") && preview!=null && transientFailure(answer.message())) {
                    confirmNeedsStatus=true;
                    message(answer.message()+" Aktuellen Status vor erneuter Bestätigung abfragen.");
                } else fail(answer.message());
                return;
            }
            if (!"wizard".equals(answer.operation()) || answer.special()==null)
                throw new IOException("Unvollständige Weltfreigabe-Antwort.");
            handle(request,answer.special());
        } catch (IOException | RuntimeException failure) {
            if (!current.getAsBoolean()) { close();return; }
            var cause=failure instanceof CompletionException && failure.getCause()!=null?failure.getCause():failure;
            fail(cause.getMessage()==null?"Weltfreigabe nicht bestätigt.":cause.getMessage());
        }
    }

    private static boolean transientFailure(String message) {
        return List.of("Dienst nicht verfügbar.","Simulation pausiert.","Eingang ausgelastet. Später erneut versuchen.",
                "Hintergrundübertragungen ausgelastet. Später erneut versuchen.").contains(message);
    }

    private void completeFile() throws IOException {
        var done=file;
        file=null;
        if (fileOperation==FileOperation.READ) {
            upload=(WizardWorldExchange.Upload)done.join();
            send(data("mode","begin","base",upload.base()),"Paketübertragung vorbereiten …");
        } else {
            try (var staged=(WizardWorldExchange.Staged)done.join()) {
                staged.publish(()->!closed && current.getAsBoolean());
                message("Geprüfter Export geschrieben · "+staged.destination());
            }
        }
    }

    private void handle(Request request,Struct answer) throws IOException {
        String mode=text(answer,"mode");
        if (mode.equals("error")) {
            if (answer.containsFields("fightState") && preview!=null && request.mode.equals("confirm")) {
                preview=new Preview(preview.key,preview.base,preview.fingerprint,preview.total,preview.removals,
                        preview.yieldTotal,preview.itemTotal,text(answer,"fightState"),preview.fightTotal,text(answer,"message"));
                message(text(answer,"message"));
            } else if (request.mode.equals("compare-apply") && comparison!=null
                    && answer.containsFields("comparison") && comparison.key.equals(text(answer,"comparison")))
                message(text(answer,"message"));
            else fail(text(answer,"message"));
            return;
        }
        switch (request.mode) {
            case "export" -> exportReply(request,answer,mode);
            case "begin","part" -> uploadReply(request,answer,mode);
            case "compare","compare-choice" -> comparisonReply(request,answer,mode);
            case "compare-page" -> comparePageReply(request,answer,mode);
            case "compare-value" -> valueReply(answer,mode);
            case "compare-apply","rollback","preview-page" -> reviewReply(request,answer,mode);
            case "preview-dependencies","preview-fights","preview-yields","preview-items" -> detailsReply(request,answer,mode);
            case "confirm" -> {
                expect(mode,"confirmed");
                clearDraft();
                message("Freigabe "+text(answer,"release")+" bestätigt. Wirksamkeit im Status prüfen.");
            }
            case "status" -> historyReply(request,answer,mode);
            case "status-definitions" -> definitionsReply(request,answer,mode);
            case "discard" -> { expect(mode,"discard");message("Weltentwurf verworfen."); }
            default -> throw new IOException("Unerwartete Weltfreigabe-Antwort.");
        }
    }

    private void exportReply(Request request,Struct answer,String mode) throws IOException {
        if (!request.body.containsFields("key")) {
            expect(mode,"export");
            download=new WizardWorldExchange.Download(answer);
        } else {
            expect(mode,"export-part");
            if (download==null) throw new IOException("Export wurde geändert.");
            download.accept(answer);
        }
        if (!download.complete()) {
            send(download.request(),"Export · "+download.received()+" von "+download.total()+" Dateien …");
            return;
        }
        var complete=download;
        var target=exportDestination;
        download=null;
        exportDestination=null;
        fileOperation=FileOperation.EXPORT;
        file=CompletableFuture.supplyAsync(()->{
            try { return complete.stage(target); }
            catch (IOException failure) { throw new CompletionException(failure); }
        },Thread::startVirtualThread).whenComplete((output,failure)->{
            if (closed && output!=null) output.close();
        });
        message("Paket verifizieren und lokal bereitstellen …");
    }

    private void uploadReply(Request request,Struct answer,String mode) throws IOException {
        expect(mode,"upload");
        if (upload==null || index(answer,"offset")!=uploadOffset) throw new IOException("Server meldet eine andere Blockposition.");
        if (request.mode.equals("begin")) {
            transfer=text(answer,"transfer");
            partLimit=Math.min(3000,index(answer,"partLimit"));
            if (upload.size()>index(answer,"limit") || partLimit<4) throw new IOException("Weltpaket ist für die Freigabe zu groß.");
        } else match(transfer,text(answer,"transfer"));
        if (uploadOffset<upload.size()) {
            int start=uploadOffset;
            String part=upload.part(start,partLimit);
            uploadOffset+=part.getBytes(StandardCharsets.UTF_8).length;
            send(data("mode","part","transfer",transfer,"offset",start,"part",part),
                    "Entwurf übertragen · "+(100L*uploadOffset/upload.size())+" % …");
        } else {
            upload=null;
            uploadOffset=0;
            send(data("mode","compare","transfer",transfer),"Ausgangsfassung, Offlineentwurf und aktive Welt vergleichen …");
            transfer=null;
        }
    }

    private void comparisonReply(Request request,Struct response,String mode) throws IOException {
        expect(mode,"compare");
        var next=new Comparison(text(response,"key"),text(response,"base"),text(response,"active"),
                index(response,"conflictTotal"),index(response,"unresolved"),index(response,"removalTotal"),index(response,"changeTotal"),index(response,"problemTotal"));
        int position=0;
        if (request.mode.equals("compare-choice")) {
            match(comparison.key,next.key);
            match(comparison.active,next.active);
            position=comparePage.offset;
        } else {
            removals.clear();
            section=next.conflicts>0?Section.CONFLICTS:next.problems>0?Section.PROBLEMS:Section.CHANGES;
            selectedConflict="";
            value=null;
        }
        comparison=next;
        active=next.active;
        compare(section,position);
    }

    private void comparePageReply(Request request,Struct answer,String mode) throws IOException {
        expect(mode,"compare-page");
        match(comparison.key,text(answer,"key"));
        match(comparison.active,text(answer,"active"));
        match(text(request.body,"section"),text(answer,"section"));
        comparePage=page(answer,index(request.body,"offset"));
        if (section==Section.CONFLICTS && !onPage(selectedConflict))
            selectConflict(comparePage.rows.isEmpty()?"":text(comparePage.rows.getFirst(),"id"));
        message("Abgleich geprüft · "+choicesOutstanding()+" offene Konflikte · "+removals.size()+" ausgewählte Entfernungen.");
    }

    private void valueReply(Struct answer,String mode) throws IOException {
        expect(mode,"compare-value");
        var selected=requestedValue;
        if (selected==null || !selectedConflict.equals(selected.id)) return;
        if (!selected.accept(answer)) {
            send(selected.request(),"Genauen Konfliktwert laden …");
            return;
        }
        value=new Conflict(selected.id,selected.side,selected.value());
        requestedValue=null;
        message("Genauer Konfliktwert geladen.");
    }

    private void reviewReply(Request request,Struct answer,String mode) throws IOException {
        expect(mode,"preview");
        if (request.mode.equals("preview-page")) match(text(request.body,"preview"),text(answer,"preview"));
        else if (request.mode.equals("compare-apply")) match(comparison.active,text(answer,"base"));
        else match(text(request.body,"base"),text(answer,"base"));
        var changed=new Preview(text(answer,"preview"),text(answer,"base"),text(answer,"fingerprint"),index(answer,"total"),
                index(answer,"removals"),index(answer,"yieldTotal"),index(answer,"itemTotal"),text(answer,"fightState"),
                index(answer,"fightTotal"),text(answer,"fightMessage"));
        if (!request.mode.equals("preview-page")) {
            clearDraft();
            detail=Detail.CHANGES;
        } else {
            match(preview.base,changed.base);
            match(preview.fingerprint,changed.fingerprint);
        }
        preview=changed;
        active=preview.base;
        previewPage=page(answer,request.body.containsFields("offset")?index(request.body,"offset"):0);
        message("Geprüfte Vorschau · "+preview.total+" Änderungen · "+preview.removals+" Entfernungen.");
    }

    private void detailsReply(Request request,Struct answer,String mode) throws IOException {
        expect(mode,request.mode);
        if (answer.containsFields("preview")) match(text(request.body,"preview"),text(answer,"preview"));
        if (answer.containsFields("base")) match(preview.base,text(answer,"base"));
        if (detail==Detail.FIGHTS) preview=new Preview(preview.key,preview.base,preview.fingerprint,preview.total,preview.removals,
                preview.yieldTotal,preview.itemTotal,text(answer,"fightState"),index(answer,"fightTotal"),text(answer,"fightMessage"));
        previewPage=page(answer,index(request.body,"offset"));
        message(detail.label+" aktualisiert.");
    }

    private void historyReply(Request request,Struct answer,String mode) throws IOException {
        expect(mode,"status");
        int offset=index(request.body,"offset");
        var base=text(answer,"base");
        if (!active.isEmpty() && !active.equals(base)) {
            clearDraft();
            definitions=Page.EMPTY;
            if (offset>0) {
                active=base;
                history(0);
                return;
            }
        }
        active=base;
        if (preview!=null && preview.base.equals(base)) confirmNeedsStatus=false;
        revision=text(answer,"revision");
        history=page(answer,offset);
        message("Aktive Weltrevision "+revision+".");
    }

    private void definitionsReply(Request request,Struct answer,String mode) throws IOException {
        expect(mode,"status-definitions");
        match(text(request.body,"base"),text(answer,"base"));
        match(text(request.body,"release"),text(answer,"release"));
        if (index(request.body,"group")!=index(answer,"group")) throw new IOException("Andere Aktivierungsgruppe erhalten.");
        if (request.body.containsFields("definition")) match(text(request.body,"definition"),text(answer,"definition"));
        definitions=page(answer,index(request.body,"offset"));
        message("Definitionen und direkte Abhängigkeiten geladen.");
    }

    private static Page page(Struct answer,int offset) throws IOException {
        var items=rows(answer,"rows");
        var next=text(answer,"next");
        if (!next.isEmpty() && (items.isEmpty() || !next.equals(Integer.toString(Math.addExact(offset,items.size())))))
            throw new IOException("Seite wurde während der Abfrage geändert.");
        return new Page(items,offset,next);
    }

    private static void expect(String mode,String expected) throws IOException { match(expected,mode); }
    private static void match(String wanted,String actual) throws IOException {
        if (!wanted.equals(actual)) throw new IOException("Antwort gehört zu einer anderen Weltfassung oder Aktion.");
    }

    private void clearDraft() {
        upload=null;uploadOffset=0;transfer=null;
        confirmNeedsStatus=false;
        requestedValue=null;comparison=null;preview=null;value=null;selectedConflict="";
        comparePage=Page.EMPTY;previewPage=Page.EMPTY;removals.clear();
    }

    private void fail(String reason) {
        pending=null;
        clearDraft();
        download=null;exportDestination=null;
        message(reason==null || reason.isBlank()?"Auftrag nicht bestätigt.":reason);
    }

    @Override public void close() {
        closed=true;
        pending=null;
        clearDraft();
        download=null;exportDestination=null;
        var task=file;
        file=null;
        if (task!=null && fileOperation==FileOperation.EXPORT) task.whenComplete((output,failure)->{
            if (output instanceof WizardWorldExchange.Staged staged) staged.close();
        });
        history=Page.EMPTY;definitions=Page.EMPTY;active="";revision="";dependencyDefinition="";
        message("");
    }
}
