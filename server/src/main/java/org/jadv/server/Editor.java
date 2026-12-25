package org.jadv.server;

import com.google.protobuf.Struct;
import de.jadventure.world.Editions;
import de.jadventure.world.Party;
import java.util.UUID;
import static de.jadventure.world.GroundDraft.*;
import static org.jadv.protocol.Wizard.*;

/** Wizard editing commands under the same lock as game steps and direct actions. */
final class Editor {
    /** Stateless dispatcher. */
    private Editor() {}

    /**
     * @param party active world
     * @param action checked operation name
     * @param body request attributes
     * @param user authenticated author
     * @param store transaction boundary
     * @return comparison or target description
     */
    static Struct command(Party party,String action,Struct body,UUID user,Possessions store) {
        Editions map=party.terrain();
        if (action.equals("editHistory")) return compare(action,map.revision(index(body,"version")));
        Target target=Target.valueOf(text(body,"target"));
        var scope=map.scope(target);
        if (action.equals("editScope")) return data("action",action,"target",target.name(),"version",map.version(),
                "width",scope.width(),"height",scope.height(),"uses",scope.uses());
        if (!action.equals("editCheck") && !action.equals("editApply"))
            throw new IllegalArgumentException("Unbekannter Editorauftrag.");
        var cells=body.containsFields("packed")?unpack(text(body,"packed")):rows(body,"cells").stream().map(row->{
            String symbol=text(row,"value");
            if (symbol.length()!=1) throw new IllegalArgumentException("Ungültiger Pinsel.");
            return new Cell(index(row,"x"),index(row,"y"),symbol.charAt(0));
        }).toList();
        return compare(action,party.edit(target,index(body,"base"),cells,index(body,"restore"),
                user,text(body,"description"),action.equals("editApply")?store::publish:null));
    }

    /**
     * @param action request operation
     * @param r immutable preview or stored comparison
     * @return bounded row set with attribution
     */
    private static Struct compare(String action,Editions.Revision r) {
        return data("action",action,"version",r.version(),"target",r.target().name(),"author",r.author().toString(),
                "time",r.time(),"description",r.description(),"cells",r.changes().stream().map(d->data(
                        "x",d.x(),"y",d.y(),"before",String.valueOf(d.before()),"value",String.valueOf(d.after()))).toList());
    }
}
