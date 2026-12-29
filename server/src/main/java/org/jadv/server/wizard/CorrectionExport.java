package org.jadv.server.wizard;

import com.google.protobuf.Struct;
import de.jadventure.world.encounter.NpcCorrections;
import de.jadventure.world.simulation.facade.Party;
import java.util.UUID;

import static org.jadv.protocol.extension.Wizard.data;
import static org.jadv.protocol.extension.Wizard.index;
import static org.jadv.protocol.extension.Wizard.text;

/** Stable pages of anonymous correction totals, scoped to one wizard and visit. */
public record CorrectionExport(String visit,UUID key,UUID level,NpcCorrections.Report report) {
    private static final int PAGE=256;
    private static final String PREFIX="authored-";

    /** @param visit current wizard visit @param party authoritative level @return an independent frozen export */
    public static CorrectionExport capture(String visit,Party party) {
        if (!party.level().startsWith(PREFIX)) throw new IllegalArgumentException("Ein Level der Autorenwelt betreten.");
        return new CorrectionExport(visit,UUID.randomUUID(),UUID.fromString(party.level().substring(PREFIX.length())),
                party.hourlyCorrections());
    }

    /** @param requiredVisit current wizard visit @param request export token and offset @return a bounded aggregate page */
    public Struct page(String requiredVisit,Struct request) {
        int offset=request.containsFields("offset")?index(request,"offset"):0;
        String token=request.containsFields("key")?text(request,"key"):"";
        if (!visit.equals(requiredVisit) || !token.isEmpty() && !key.toString().equals(token)
                || offset>report.cells().size() || token.isEmpty() && offset!=0) {
            throw new IllegalArgumentException("Korrekturexport gehört nicht zu diesem Besuch.");
        }
        var cells=report.cells().stream().skip(offset).limit(PAGE).map(cell->data("hour",cell.hour(),
                "x",cell.x(),"y",cell.y(),"count",cell.count(),"actors",cell.actors())).toList();
        var hours=offset==0?report.hours().stream().map(hour->data("hour",hour.hour(),"count",hour.count(),
                "actors",hour.actors())).toList():java.util.List.of();
        int end=offset+cells.size();
        return data("action","corrections-hourly","key",key.toString(),"level",level.toString(),
                "hours",hours,"cells",cells,"next",end==report.cells().size()?"":Integer.toString(end));
    }
}
