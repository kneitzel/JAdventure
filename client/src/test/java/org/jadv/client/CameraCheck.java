// JADV-51 JADV-52 JADV-53 · P38
package org.jadv.client;

import java.net.URI;
import org.jadv.protocol.AccountConnection;
import org.jadv.protocol.Command;
import org.jadv.protocol.Point;
import org.jadv.protocol.Roster;

/** Exercises the bounded projection and explicit recovery before rendering. */
public final class CameraCheck {
    /** Test launcher only. */
    private CameraCheck() {}

    /**
     * @param args isolated address from check-accounts.py
     * @throws Exception on projection or protocol errors
     */
    public static void main(String[] args) throws Exception {
        var address=URI.create(args[0]);
        if (!"127.0.0.1".equals(address.getHost())) throw new IllegalArgumentException("loopback only");
        try (var conn=new AccountConnection(address)) {
            var password=System.getenv("JADV_TEST_SECRET");
            conn.send("hello");
            conn.send("register","Camera",password,"","");
            conn.send("login","Camera",password,"","");
            var id=conn.send("create",Roster.command("Camera","human",null).choose("paladin")).roster().heroes().getFirst().id();
            var roster=conn.send("enter",Roster.command("","",id).choose("paladin")).roster();
            if (!"grenzland".equals(roster.level())) throw new AssertionError("level");
            var first=conn.send("frame").play();
            if (first.patch().left()!=0 || first.patch().top()!=0 || first.patch().cells().length()!=9216
                    || first.patch().cells().charAt(15*96+64)!='?' || first.patch().cells().charAt(15*96+17)!='w') throw new AssertionError("initial window");
            var delta=conn.poll(first.sequence());
            if (delta.play().patch()!=null) throw new AssertionError("unnecessary update");
            var repair=conn.send("frame").play();
            if (repair.base()!=0 || !repair.patch().equals(first.patch())) throw new AssertionError("missing refresh");
            var target=new Point(70.5,15.5);
            conn.play(new Command("move","journey","",target.x(),target.y()));
            conn.look(new Point(4095,4095));
            var changed=conn.send("frame").play();
            if (changed.patch().left()!=4000 || changed.patch().top()!=4000 || !changed.patch().cells().equals("?".repeat(9216))
                    || !target.equals(changed.frame().actors().getFirst().target())) throw new AssertionError("remote");
            conn.look(null);
            if (conn.send("frame").play().patch().cells().charAt(15*96+64)!='?') throw new AssertionError("recentre");
            conn.send("logout");
            System.out.println("OK: 9216 cells, unchanged delta bytes="+delta.encode().length+", gap, camera and route");
        }
    }
}
