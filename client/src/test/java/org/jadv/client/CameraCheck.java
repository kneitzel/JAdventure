// JADV-51 JADV-52 JADV-53 JADV-148 · P38 P144
package org.jadv.client;

import java.awt.image.BufferedImage;
import java.net.URI;
import java.util.concurrent.TimeUnit;
import java.util.function.Predicate;
import org.jadv.client.exploration.ExploreMap;
import org.jadv.client.render.terrain.TerrainTile;
import org.jadv.client.session.facade.AccountSession.Page;
import org.jadv.client.session.facade.AccountSession;
import org.jadv.client.workspace.tools.Tools;
import org.jadv.protocol.codec.Play;
import org.jadv.protocol.codec.Roster;
import org.jadv.protocol.connection.AccountConnection;
import org.jadv.protocol.map.Patch;
import org.jadv.protocol.message.Command;
import org.jadv.protocol.terrain.Point;

/** Exercises the bounded projection and explicit recovery before rendering. */
public final class CameraCheck {
    /** Test launcher only. */
    private CameraCheck() {}

    /**
     * Exercise both the reference connection and the streaming camera.
     * @param args isolated address and fresh profile phase from check-accounts.py
     * @throws Exception on projection or protocol errors
     */
    public static void main(String[] args) throws Exception {
        var address=URI.create(args[0]);
        if (!"127.0.0.1".equals(address.getHost())) throw new IllegalArgumentException("loopback only");
        var accounts=AccountCheck.loopback(Integer.toString(address.getPort()));
        var password=System.getenv("JADV_TEST_SECRET");
        if (!"journey".equals(args[1]) && !"device".equals(args[1])) throw new IllegalArgumentException("phase");
        boolean first="journey".equals(args[1]);
        if (first) reference(address,password);
        try (var session=new AccountSession()) {
            accounts.login(session,"Camera",password);
            session.list();
            accounts.await(session,Page.ROSTER,"geladen");
            var hero=session.roster().heroes().getFirst();
            session.select(hero.id());
            accounts.await(session,Page.ROSTER,"ausgewählt");
            session.join("");
            accounts.await(session,Page.WORLD,"");
            var start=await(session,null,view->true);
            if (first) travel(session,start);
            else recall(session,start);
            session.leave();
            pixel(session,new Point(17.5,15.5),TerrainTile.DARK);
            if (session.window(null)!=null || !session.surfaces().isEmpty()) throw new AssertionError("old map");
            accounts.await(session,Page.ROSTER,"");
            if (!first) {
                session.create("Scout","human","paladin");
                accounts.await(session,Page.ROSTER,"erstellt");
                var other=session.roster().heroes().stream().filter(h->h.name().equals("Scout")).findFirst().orElseThrow();
                session.select(other.id());
                accounts.await(session,Page.ROSTER,"ausgewählt");
                session.join("");
                accounts.await(session,Page.WORLD,"");
                var fresh=await(session,null,view->true);
                if (fresh.patch().cells().charAt(15*96+70)!='?') throw new AssertionError("shared exploration");
                session.leave();
                accounts.await(session,Page.ROSTER,"");
            }
            session.logout();
            accounts.await(session,Page.ENTRY,"Abgemeldet");
        }
        System.out.println("OK: streaming camera "+args[1]);
    }

    /** Exercise the independent pull comparison without sharing its local pages.
     * @param address isolated server
     * @param password temporary account password
     * @throws Exception on projection or protocol errors */
    private static void reference(URI address,String password) throws Exception {
        try (var conn=new AccountConnection(address)) {
            conn.send("hello");
            conn.send("register","Camera",password,"","");
            conn.send("login","Camera",password,"","");
            var id=conn.send("create",Roster.command("Camera","human",null).choose("paladin")).roster().heroes().getFirst().id();
            var roster=conn.send("enter",Roster.command("","",id).choose("paladin")).roster();
            if (!"grenzland".equals(roster.level())) throw new AssertionError("level");
            var firstPacket=conn.send("frame");
            var first=firstPacket.play();
            if (first.patch().left()!=0 || first.patch().top()!=0 || first.patch().cells().length()!=9216
                    || first.patch().cells().charAt(15*96+64)!='?' || first.patch().cells().charAt(15*96+17)!='w') throw new AssertionError("initial window");
            var chart=new org.jadv.protocol.map.PersonalMap();
            chart.replace(first.patch());
            var far=new Point(4095,4095);
            if (!chart.window(far).cells().equals("?".repeat(9216))) throw new AssertionError("local pan");
            var delta=conn.poll(first.sequence());
            if (delta.play().terrain()!=null || delta.play().patch()!=null) throw new AssertionError("unnecessary update");
            var repair=conn.send("frame").play();
            if (repair.base()!=0 || !repair.patch().equals(first.patch())) throw new AssertionError("missing refresh");
            if (conn.currentPull(firstPacket) || repair.frame().revision()<first.frame().revision())
                throw new AssertionError("late response");
            conn.look(far);
            var pan=conn.send("frame").play();
            if (pan.terrain().count()!=0 || !conn.needsMemory()) throw new AssertionError("camera fetch");
            var remote=conn.send("frame").play();
            if (remote.terrain().count()!=0 || remote.terrain().recalled()==null || conn.needsMemory()
                    || !remote.patch().cells().equals("?".repeat(9216))) throw new AssertionError("foreign memory");
            conn.look(null);
            var back=conn.send("frame").play();
            if (back.terrain().count()!=0 || !back.patch().equals(first.patch())) throw new AssertionError("repeat");
            chart.clear();
            if (chart.window(far)!=null) throw new AssertionError("unreliable baseline");
            chart.replace(repair.patch());
            var target=new Point(70.5,15.5);
            conn.play(new Command("move","journey","",target.x(),target.y()));
            conn.look(far);
            var changed=conn.send("frame").play();
            if (changed.patch().left()!=4000 || changed.patch().top()!=4000 || !changed.patch().cells().equals("?".repeat(9216))
                    || !target.equals(changed.frame().actors().getFirst().target())) throw new AssertionError("remote");
            if (!changed.patch().equals(chart.window(far))) throw new AssertionError("unvisited corner");
            chart.replace(changed.patch());
            if (!chart.window(new Point(17,15)).cells().equals("?".repeat(9216)))
                throw new AssertionError("unattributed current became personal memory");
            conn.look(null);
            if (conn.send("frame").play().patch().cells().charAt(15*96+64)!='?') throw new AssertionError("recentre");
            conn.send("logout");
            if (conn.currentPull(firstPacket) || conn.needsMemory()) throw new AssertionError("old visit");
            try (var device=new AccountConnection(address)) {
                device.send("hello");
                device.send("login","Camera",password,"","");
                device.send("enter",Roster.command("","",id).choose("paladin"));
                var baseline=device.send("frame").play();
                if (baseline.base()!=0 || baseline.terrain().eye()==null || baseline.terrain().strength()<0
                        || baseline.patch().cells().charAt(15*96+17)!='w') throw new AssertionError("new device");
                device.send("logout");
            }
            System.out.println("OK: 9216 cells, unchanged delta bytes="+delta.encode().length+", gap, camera, route and device");
        }
    }

    /** Reframe locally and move while the server is displaying an unexplored corner.
     * @param session game controller
     * @param start initial release
     * @throws InterruptedException if stopped */
    private static void travel(AccountSession session,Play start) throws InterruptedException {
        var home=new Point(17.5,15.5);
        var far=new Point(4095,4095);
        var before=session.statistics().requests();
        for (int i=0;i<100;i++) session.look(new Point(18+i/10.0,15));
        if (session.statistics().requests()!=before || !session.window(far).cells().equals("?".repeat(9216)))
            throw new AssertionError("local pan");
        pixel(session,far,TerrainTile.DARK);
        var pan=await(session,far,view->view.patch().left()==4000 && view.terrain()!=null
                && view.terrain().recalled()!=null);
        if (!pan.patch().equals(session.window(far)) || pan.terrain().count()!=0
                || !pan.patch().cells().equals("?".repeat(9216)) || !session.window(home).equals(start.patch())
                || session.statistics().requests()!=before+2) throw new AssertionError("stream pan or recall");
        for (int i=0;i<30;i++) {
            session.tick();
            session.look(far);
            Thread.sleep(10);
        }
        if (session.statistics().requests()!=before+2) throw new AssertionError("idle camera polled");
        if (!session.play(new Command("run","fast","",0,0))
                || !session.play(new Command("move","cross","",70.5,15.5))) throw new AssertionError("journey");
        var remote=await(session,far,view->view.frame().actors().stream()
                .anyMatch(a->a.observation()==0 && a.x()==70.5 && a.y()==15.5));
        if (remote.patch().left()!=4000 || !remote.patch().cells().equals("?".repeat(9216))
                || !session.window(home).remembered(15*96+17)) throw new AssertionError("detached travel");
        pixel(session,home,0x8a8a8a);
        var back=await(session,null,view->view.patch().left()==Patch.origin(70.5,4096));
        if (back.patch().cells().charAt(15*96+70-back.patch().left())=='?') throw new AssertionError("follow");
        pixel(session,new Point(70.5,15.5),0xffd883);
    }

    /** A clean second JVM cannot use the old device's pages to satisfy this private read.
     * @param session game controller
     * @param start release on another device
     * @throws InterruptedException if stopped */
    private static void recall(AccountSession session,Play start) throws InterruptedException {
        var home=new Point(17.5,15.5);
        int cell=15*96+17;
        if (start.patch().left()<=17 || session.window(home).cells().charAt(cell)!='?')
            throw new AssertionError("unexpected device history");
        pixel(session,home,TerrainTile.DARK);
        var before=session.statistics().requests();
        var restored=await(session,home,view->view.patch().left()==0 && view.patch().remembered(cell));
        if (restored.patch().cells().charAt(cell)!='w' || restored.terrain().recalled()==null
                || restored.terrain().recalled().isEmpty() || session.statistics().requests()!=before+2
                || !session.window(home).equals(restored.patch())) throw new AssertionError("missing private history");
        // The observed path has RGB 211/162/107. Its weighted brightness gives grey 138.
        pixel(session,home,0x8a8a8a);
    }

    /** Draw a real tool frame and sample its central field or character marker.
     * @param session game controller
     * @param centre centre of the field to sample
     * @param expected required RGB without alpha */
    private static void pixel(AccountSession session,Point centre,int expected) {
        var image=new BufferedImage(256,256,BufferedImage.TYPE_INT_RGB);
        var g=image.createGraphics();
        try {
            var view=session.world();
            var actor=view==null?null:view.frame().actors().stream().filter(a->a.observation()==0).findFirst().orElseThrow();
            var player=actor==null?null:new Point(actor.x(),actor.y());
            ExploreMap.draw(g,new Tools.Box(0,0,256,256),session.window(centre),player,centre,session.surfaces(), null);
            if ((image.getRGB(128,128)&0xffffff)!=expected) throw new AssertionError("map centre pixel");
        } finally {
            g.dispose();
        }
    }

    /** Pump the game loop while exercising both presentation paths on every publication.
     * @param session game controller
     * @param centre detached viewport, null for follow
     * @param ready condition on the confirmed view
     * @return matching release
     * @throws InterruptedException if stopped */
    private static Play await(AccountSession session,Point centre,Predicate<Play> ready) throws InterruptedException {
        long until=System.nanoTime()+TimeUnit.SECONDS.toNanos(45);
        do {
            session.tick();
            session.look(centre);
            var view=session.world();
            if (view!=null && view.patch()!=null) {
                if (session.window(null)!=view.patch()) throw new AssertionError("mismatched publication");
                if (ready.test(view)) return view;
            }
            Thread.sleep(10);
        } while (System.nanoTime()<until);
        throw new AssertionError("camera timeout: "+session.page());
    }
}
