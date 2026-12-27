package org.jadv.server;

import com.google.protobuf.Struct;
import de.jadventure.world.Party;
import static org.jadv.protocol.Wizard.*;

/** Bounded privileged reads, called only after the session authority checks the wizard flag. */
final class Inspector {
    /** Maximum edge of an independently requested rectangle. */
    private static final int SIDE=256;
    /** Maximum number of entity records per reply. */
    private static final int PAGE=256;

    /** Stateless operations only. */
    private Inspector() {}

    /**
     * @param party authoritative live instance
     * @param worlds current arrival owner
     * @param action inspection operation
     * @param body request attributes
     * @return bounded slice, independent of all personal windows
     */
    static Struct read(Party party,Worlds worlds,String action,Struct body) {
        if (action.equals("inspect")) {
            int offset=index(body,"offset");
            var list=party.inspect();
            if (offset>list.size()) throw new IllegalArgumentException("Ungültige Seite");
            var rows=list.stream().skip(offset).limit(PAGE).map(e->data("kind",e.kind(),"key",e.key(),
                    "arrival",e.kind().equals("player")?worlds.arrival(java.util.UUID.fromString(e.key())):"",
                    "label",e.label(),"x",e.position().x(),"y",e.position().y(),"seconds",e.seconds())).toList();
            return data("action",action,"offset",offset,"total",list.size(),"rows",rows,"types",party.terrain().palette().size(),"version",party.terrain().version());
        }
        if (!action.equals("region")) throw new IllegalArgumentException("Unbekannter Magierauftrag.");
        var terrain=party.terrain();
        int x=index(body,"x"),y=index(body,"y");
        var target=body.containsFields("target")?de.jadventure.world.GroundDraft.Target.valueOf(text(body,"target"))
                :de.jadventure.world.GroundDraft.Target.INSTANCE;
        var scope=terrain.scope(target);
        if (x>=scope.width() || y>=scope.height()) throw new IllegalArgumentException("Außerhalb der Karte.");
        int width=Math.min(SIDE,scope.width()-x),height=Math.min(SIDE,scope.height()-y);
        var cells=new char[width*height];
        for (int j=0;j<height;j++) for (int i=0;i<width;i++) cells[j*width+i]=terrain.read(target,x+i,y+j);
        return data("action",action,"x",x,"y",y,"width",width,"height",height,"version",terrain.version(),"cells",new String(cells));
    }
}
