package org.jadv.server.wizard;

import com.google.protobuf.Struct;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;
import org.jadv.protocol.codec.AccountPacket;
import org.jadv.protocol.codec.Roster;
import org.jadv.protocol.map.Patch;
import org.jadv.protocol.sync.Updates;
import org.jadv.server.account.Accounts;
import org.jadv.server.adapter.jdbc.Database;
import org.jadv.server.session.facade.Sessions;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import static org.jadv.protocol.extension.Wizard.*;
import static org.junit.jupiter.api.Assertions.*;

/** Two authors at the bridge, with separate normal observations. */
@Tag("JADV-61") @Tag("JADV-62")
final class EditorTest {
    /** Created by JUnit. */
    EditorTest() {}

    /**
     * @param action preflight or apply
     * @param base observed revision
     * @param target independent scope
     * @param restore revision to reverse
     * @param cells requested replacements
     * @return request
     */
    private static Struct edit(String action,int base,String target,int restore,Struct... cells) {
        return data("action",action,"target",target,"base",base,"description","Ufer","restore",restore,
                "cells",List.of(cells));
    }

    /**
     * @param world running authority
     * @param token normal game session
     * @return personal camera window
     */
    private static Patch patch(Sessions world,String token) {
        return world.play(token,AccountPacket.command(1,"frame","","","",""),new Updates()).patch();
    }

    /**
     * @param world running authority
     * @param token active author
     * @param key target player
     * @param x new column
     */
    private static void move(Sessions world,String token,String key,double x) {
        var page=world.wizard(token,data("action","inspect","offset",0));
        var target=rows(page,"rows").stream().filter(row->text(row,"key").equals(key)).findFirst().orElseThrow();
        world.wizard(token,data("action","teleport","key",key,"arrival",text(target,"arrival"),"x",x,"y",15.5));
    }

    /**
     * @param temp disposable database
     * @throws Exception on failed storage
     */
    @Test void bridge(@TempDir Path temp) throws Exception {
        var db=new Database(Map.of("JADV_DB_PROFILE","h2","JADV_DB_PATH",temp.resolve("test").toString(),
                "JADV_ACCOUNT_LEVEL","grenzland"));
        db.initialize();
        db.retain();
        try {
            var accounts=new Accounts(db);
            var world=new Sessions(accounts);
            var tokens=new String[2];
            var heroes=new String[2];
            for (int i=0;i<2;i++) {
                String name=i==0?"Amber":"Azure";
                var user=accounts.create(name,"test-wizard-password",false,false,true);
                var hero=accounts.getHeroes().create(user.id(),name,"human");
                heroes[i]=hero.id().toString();
                tokens[i]=world.login(name,"test-wizard-password",false).token();
                world.roster(tokens[i],"enter",Roster.command("","",hero.id()).choose("paladin"));
                world.wizard(tokens[i],data("action","enable"));
                move(world,tokens[i],heroes[i],61.5);
            }
            String a=tokens[0],b=tokens[1];
            move(world,a,heroes[1],24.5);
            var water=data("x",64,"y",15,"value","~");
            var other=data("x",65,"y",15,"value","~");
            var change=edit("editApply",0,"INSTANCE",0,water,other);
            world.wizard(a,edit("editCheck",0,"INSTANCE",0,water,other));
            move(world,b,heroes[1],63.8);
            assertTrue(assertThrows(IllegalArgumentException.class,()->world.wizard(a,change))
                    .getMessage().contains("Spieler"));
            assertTrue(accounts.getPossessions().revisions().isEmpty());
            assertEquals("==",text(world.wizard(a,data("action","region","x",64,"y",15)),"cells").substring(0,2));
            move(world,a,heroes[1],24.5);
            assertEquals(1,index(world.wizard(a,change),"version"));
            var bank=patch(world,a);
            assertEquals('~',bank.cells().charAt(15*96+64-bank.left()));
            var far=patch(world,b);
            assertEquals('=',far.cells().charAt(15*96+64));
            assertTrue(far.remembered(15*96+64));
            var neighbour=data("x",68,"y",12,"value","w");
            var conflict=edit("editApply",0,"INSTANCE",0,neighbour,water);
            assertTrue(assertThrows(IllegalArgumentException.class,()->world.wizard(b,conflict))
                    .getMessage().contains("Konflikt"));
            assertEquals(2,index(world.wizard(b,edit("editApply",0,"INSTANCE",0,neighbour)),"version"));
            for (var bad:List.of(data("x",120,"y",12,"value","~"),data("x",12,"y",16,"value","~"))) {
                assertThrows(IllegalArgumentException.class,()->world.wizard(a,edit("editApply",2,"INSTANCE",0,bad)));
            }
            move(world,a,heroes[0],68.5);
            world.wizard(a,edit("editApply",2,"INSTANCE",0,data("x",68,"y",15,"value","w"),
                    data("x",69,"y",13,"value","w")));
            world.wizard(a,data("action","teleport","key",heroes[0],
                    "arrival",world.getWorlds().arrival(java.util.UUID.fromString(heroes[0])),"x",69.5,"y",13.5));
            assertThrows(IllegalArgumentException.class,()->world.wizard(a,edit("editApply",3,"INSTANCE",3)));
            move(world,a,heroes[0],68.5);
            world.wizard(a,edit("editApply",3,"INSTANCE",1));
            assertEquals(4,accounts.getPossessions().revisions().size());
            world.wizard(a,edit("editApply",4,"PART",0,data("x",0,"y",0,"value","w")));
            for (String layer:List.of("MAP","LEVEL","INSTANCE")) for (int y:new int[]{14,94}) {
                var response=world.wizard(a,data("action","region","target",layer,"x",62,"y",y));
                assertEquals(layer.equals("INSTANCE")?'=':'w',text(response,"cells").charAt(0));
            }
            world.wizard(a,edit("editApply",5,"MAP",0,data("x",62,"y",14,"value","g")));
            world.wizard(a,edit("editApply",6,"LEVEL",0,data("x",62,"y",14,"value","~")));
            assertEquals('g',text(world.wizard(a,data("action","region","target","MAP","x",62,"y",14)),"cells").charAt(0));
            assertEquals('~',text(world.wizard(a,data("action","region","target","LEVEL","x",62,"y",14)),"cells").charAt(0));
        } finally { db.release(); }
    }

    /** @throws Exception on a wire size or framing regression */
    @Test void bounded() throws Exception {
        var scope=new de.jadventure.world.terrain.GroundDraft.Scope(de.jadventure.world.terrain.GroundDraft.Target.INSTANCE,4096,4096,"Test");
        var draft=new de.jadventure.world.terrain.GroundDraft(scope,0);
        draft.paint(de.jadventure.world.terrain.GroundDraft.rectangle(scope,4080,4080,16,16,'~'));
        var cmd=data("action","editApply","base",0,"target","INSTANCE","description","Ä".repeat(160),
                "restore",0,"packed",draft.packed());
        byte[] wire=AccountPacket.command(1,"wizard","","","","").special(cmd).encode();
        assertTrue(wire.length<=4096);
        assertEquals(draft.cells(),de.jadventure.world.terrain.GroundDraft.unpack(text(AccountPacket.decode(wire).special(),"packed")));
        assertThrows(IllegalArgumentException.class,()->de.jadventure.world.terrain.GroundDraft.unpack("abc"));
    }

    /**
     * @param temp disposable reference instance
     * @throws Exception on storage failure
     */
    @Test @Tag("JADV-57") void crossingAfterRestart(@TempDir Path temp) throws Exception {
        var db=new Database(Map.of("JADV_DB_PROFILE","h2","JADV_DB_PATH",temp.resolve("crossing").toString(),
                "JADV_ACCOUNT_LEVEL","grenzland"));
        db.initialize();
        db.retain();
        try {
            var accounts=new Accounts(db);
            var world=new Sessions(accounts);
            var author=accounts.create("Builder","test-wizard-password",false,false,true);
            var wizard=accounts.getHeroes().create(author.id(),"Builder","human");
            var visitor=accounts.create("Walker","test-walker-password",false,false,false);
            var ordinary=accounts.getHeroes().create(visitor.id(),"Walker","human");
            var a=world.login("Builder","test-wizard-password",false).token();
            var b=world.login("Walker","test-walker-password",false).token();
            world.roster(a,"enter",Roster.command("","",wizard.id()).choose("paladin"));
            world.roster(b,"enter",Roster.command("","",ordinary.id()).choose("paladin"));
            world.wizard(a,data("action","enable"));
            move(world,a,wizard.id().toString(),61.5);
            move(world,a,ordinary.id().toString(),64.5);
            var draft=new de.jadventure.world.terrain.GroundDraft(new de.jadventure.world.terrain.GroundDraft.Scope(
                    de.jadventure.world.terrain.GroundDraft.Target.INSTANCE,4096,4096,"Grenzland"),0);
            draft.paint(de.jadventure.world.terrain.GroundDraft.rectangle(draft.getScope(),62,14,4,3,'~'));
            var apply=data("action","editApply","base",0,"target","INSTANCE","description","Brücke",
                    "restore",0,"packed",draft.packed());
            assertThrows(IllegalArgumentException.class,()->world.wizard(a,apply));
            move(world,a,ordinary.id().toString(),24.5);
            assertEquals(12,rows(world.wizard(a,apply),"cells").size());
            var bank=patch(world,a);
            assertEquals('~',bank.cells().charAt(15*96+64-bank.left()));
            world.logout(a);
            world.logout(b);
            var restarted=new Sessions(new Accounts(db));
            var token=restarted.login("Walker","test-walker-password",false).token();
            restarted.roster(token,"enter",Roster.command("","",ordinary.id()).choose("paladin"));
            var far=patch(restarted,token);
            assertTrue(far.remembered(15*96+64));
            assertEquals('=',far.cells().charAt(15*96+64));
            var next=restarted.login("Builder","test-wizard-password",false).token();
            restarted.roster(next,"enter",Roster.command("","",wizard.id()).choose("paladin"));
            restarted.wizard(next,data("action","enable"));
            move(restarted,next,ordinary.id().toString(),61.5);
            var back=patch(restarted,token);
            assertEquals('~',back.cells().charAt(15*96+64-back.left()));
            assertEquals(12,rows(restarted.wizard(next,edit("editApply",1,"INSTANCE",1)),"cells").size());
            var restored=patch(restarted,token);
            assertEquals('=',restored.cells().charAt(15*96+64-restored.left()));
        } finally { db.release(); }
    }
}
