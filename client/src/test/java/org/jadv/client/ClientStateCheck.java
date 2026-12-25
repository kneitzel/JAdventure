package org.jadv.client;

import com.google.protobuf.Struct;
import de.neitzel.fx.docking.DockableId;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import java.util.function.Consumer;
import javafx.animation.Animation;
import javafx.scene.Scene;
import javafx.scene.control.Button;
import javafx.scene.control.Label;
import javafx.scene.control.TextField;
import javafx.scene.layout.StackPane;
import javafx.stage.Stage;
import org.jadv.protocol.AccountPacket;
import org.jadv.protocol.Game;
import org.jadv.protocol.Welcome;
import static org.jadv.protocol.Wizard.*;

/** Offline FX checks for stale, rejected or ambiguous responses in the packaged client. */
final class ClientStateCheck {
    /** Test utilities only. */
    private ClientStateCheck() {}

    /** Wrap a simulated server response for a tool.
     * @param message synthetic response
     * @return data packet for the chosen tool */
    private static AccountPacket response(Struct message) {
        return AccountPacket.command(1,"reply","","","","").special(message);
    }

    /** Exercise the private tools within one FX event, before timers can poll a real server. */
    static void run() {
        var stage=new Stage();
        var scene=new Scene(new StackPane(),1000,700);
        stage.setScene(scene);
        var field=new Field(new Welcome(Game.VERSION,Game.CONTENT,"Arno","meadow","drachenwiese","Test",
                UUID.randomUUID(),null,Game.ACCOUNT_TYPES),cmd->{},false);
        var workspace=new GameWorkspace(stage,new Label("Test"),stage::close,notice->{},ToolLayout.GAME,UUID.randomUUID());
        var group=new GroupTools(workspace,field,notice->{});
        var journal=new JournalTools(workspace);
        var loot=new LootTools(workspace);
        var skills=new SkillTools(workspace,field);
        var trade=new TradeTools(workspace);
        var checks=new BookingChecks();
        var workshop=new WorkshopTools(workspace,checks);
        try {
            workspace.start();
            var label=workspace.leave.getText();
            workspace.travelling(true);
            if (!workspace.leave.isDisable() || !workspace.wizard.isDisable() || !workspace.leave.getText().contains("Reise"))
                throw new AssertionError("leave while travelling");
            workspace.travelling(false);
            if (workspace.leave.isDisable() || workspace.wizard.isDisable() || !label.equals(workspace.leave.getText()))
                throw new AssertionError("leave after travel");
            workspace.show(new DockableId("group"));
            scene.getRoot().applyCss();
            group(group,scene);
            if (!group.queued()) throw new AssertionError("departure with unsent chat");
            workspace.travelling(true);
            if (!group.chat.isDisabled()) throw new AssertionError("chat while travelling");
            workspace.travelling(false);
            if (group.chat.isDisabled()) throw new AssertionError("chat after travel");
            workspace.show(new DockableId("journal"));
            scene.getRoot().applyCss();
            journal.answer(response(data("factions","","warrants",List.of(),"daily","yes","chapters",List.of())));
            if (scene.lookup("#journal-daily")==null) throw new AssertionError("missing daily offer");
            journal.answer(null);
            if (scene.lookup("#journal-daily")!=null || scene.lookup("#journalOpen").isDisabled())
                throw new AssertionError("unconfirmed journal");
            workspace.show(new DockableId("loot"));
            scene.getRoot().applyCss();
            var reward=(Label)scene.lookup("#rewardStatus");
            var item=data("name","Erz","key","1");
            for (boolean more:List.of(true,false)) {
                loot.answer(response(data("items",List.of(item),"history",List.of(),"balance","0","level","1","minimum",0,"more",more)));
                if (!reward.getText().contains("Weitere Beute")) throw new AssertionError("lost continuation notice");
            }
            loot.answer(response(data("items",List.of(),"history",List.of(),"balance","0","level","1","minimum",0)));
            if (reward.getText().contains("Weitere Beute")) throw new AssertionError("stale continuation notice");
            workspace.show(new DockableId("skills"));
            scene.getRoot().applyCss();
            skills(skills,scene);
            workspace.show(new DockableId("workshop"));
            scene.getRoot().applyCss();
            workspace.travelling(true);
            var collect=(Button)scene.lookup("#craftCollect");
            if (!collect.isDisabled()) throw new AssertionError("craft during travel");
            workspace.travelling(false);
            workshop(workshop,checks,scene);
            workspace.show(new DockableId("exchange"));
            scene.getRoot().applyCss();
            exchange(trade,scene);
            studio();
        } finally {
            group.stop();
            loot.stop();
            skills.stop();
            workshop.stop();
            trade.stop();
            field.stop();
            workspace.close();
            stage.close();
        }
    }

    /** JADV-84, JADV-85, JADV-86.
     * @param group local member controls
     * @param scene temporary scene */
    private static void group(GroupTools group,Scene scene) {
        var member=data("seat",1,"name","Arno","role","lead","race","Mensch","state","active",
                "area","Grenzland","combat","Im Kampf","effects","Heilung",
                "vitals",List.of(data("name","Leben","current",41500,"max",50000),
                        data("name","Ausdauer","current",1,"max",10000)));
        var packet=response(data("logging","","messages",List.of(),"following","Arno","pins",List.of(),
                "symbol","","members",List.of(member),"offers",List.of()));
        group.connect(request->{});
        group.answer(packet);
        var following=(Label)scene.lookup("#following");
        if (scene.lookup("#group-seat1")==null || following.getText().isEmpty()) throw new AssertionError("no seat");
        var seat=(Button)scene.lookup("#group-seat1");
        if (!seat.getText().contains("Ausdauer <1 / 10") || !seat.getText().contains("Leben 41 / 50") || !seat.getText().contains("Im Kampf · Grenzland")
                || !seat.getText().contains("Heilung")) throw new AssertionError("missing public values");
        seat.fire();
        var address=(TextField)scene.lookup("#groupName");
        if (address.getText().isEmpty()) throw new AssertionError("seat not addressed");
        var empty=response(data("logging","","messages",List.of(),"following","","pins",List.of(),
                "symbol","","members",List.of(),"offers",List.of()));
        group.answer(empty);
        if (!address.getText().isEmpty()) throw new AssertionError("departed recipient");
        group.answer(packet);
        ((Button)scene.lookup("#group-seat1")).fire();
        var history=group.chat.displayed();
        group.answer(null);
        group.answer(null);
        if (!history.equals(group.chat.displayed())) throw new AssertionError("poll failure in chat");
        if (!address.getText().isEmpty()) throw new AssertionError("stale address");
        address.setText("Handeingabe");
        group.answer(empty);
        group.answer(null);
        if (!address.getText().equals("Handeingabe")) throw new AssertionError("lost manual address");
        if (scene.lookup("#group-seat1")!=null || !following.getText().isEmpty()) throw new AssertionError("stale seat");
        group.answer(packet);
        if (scene.lookup("#group-seat1")==null) throw new AssertionError("seat not restored");
        var draft=(TextField)group.chat.lookup("#chatBody");
        var submit=(Button)group.chat.lookup("#chatSend");
        for (int i=0;i<10;i++) {
            draft.setText("Nachricht");
            submit.fire();
            if (draft.getText().isEmpty()!=(i<9)) throw new AssertionError("chat queue "+i);
        }
    }

    /** JADV-83, JADV-90.
     * @param skills skill list
     * @param scene temporary scene */
    private static void skills(SkillTools skills,Scene scene) {
        Button original=null;
        for (int wait:List.of(0,1000)) {
            var grant=data("selection","rank","name","Test","passive",false,"wait",wait,"cost","");
            skills.answer(response(data("resources","","message","","preparing","","skills",List.of(grant))));
            if (wait==0) {
                var button=(Button)scene.lookup("#skill-0");
                if (button==null) throw new AssertionError("missing rank");
                original=button;
            }
        }
        var cooling=(Button)scene.lookup("#skill-0");
        skills.channel=request->{ throw new AssertionError("cast during cooldown"); };
        if (cooling.isDisabled() || !"rank".equals(skills.dragKey(cooling))) throw new AssertionError("drag during cooldown");
        cooling.fire();
        if (!((Label)scene.lookup("#skillMessage")).getText().contains("nicht bereit"))
            throw new AssertionError("no cooldown feedback");
        if (original==scene.lookup("#skill-0") || !"rank".equals(skills.dragKey(original)))
            throw new AssertionError("lost rank");
        skills.answer(response(data("resources","","message","","preparing","","skills",List.of())));
        if (skills.dragKey(original)!=null) throw new AssertionError("retired rank");
    }

    /** JADV-113. A new deal must not turn a selected piece into an empty offer.
     * @param trade personal offer controls
     * @param scene temporary scene */
    private static void exchange(TradeTools trade,Scene scene) {
        var requests=new ArrayList<Struct>();
        trade.channel=requests::add;
        var items=List.of(data("id","piece","label","Schwert"));
        var goods=(javafx.scene.control.ListView<?>)scene.lookup("#swapGoods");
        var edit=(Button)scene.lookup("#swapEdit");
        trade.answer(response(data("key","one","revision",1,"items",items,"message","")));
        goods.getSelectionModel().selectFirst();
        trade.answer(response(data("key","two","revision",1,"items",items,"message","")));
        edit.fire();
        if (!edit.isDisabled() || !requests.isEmpty()) throw new AssertionError("unintended empty offer");
        goods.getSelectionModel().selectFirst();
        edit.fire();
        if (requests.size()!=1) throw new AssertionError("selection blocked");
    }

    /** JADV-114, JADV-115.
     * @param workshop private order controls
     * @param checks retained queries
     * @param scene temporary scene */
    private static void workshop(WorkshopTools workshop,BookingChecks checks,Scene scene) {
        workshop.channel=request->{};
        var preview=(Button)scene.lookup("#craftPreview");
        preview.fire();
        workshop.answer(response(data("message","preview","revision","1")));
        ((Button)scene.lookup("#craftCancel")).fire();
        workshop.answer(AccountPacket.command(1,"error","","","",""));
        if (preview.isDisabled() || checks.job!=null) throw new AssertionError("preview stuck");
        ((Button)scene.lookup("#craftCollect")).fire();
        if (!workshop.busy()) throw new AssertionError("departure with pending job");
        workshop.answer(response(data("message","start")));
        if (!workshop.busy()) throw new AssertionError("departure before timed completion");
        var cancel=(Button)scene.lookup("#craftCancel");
        cancel.fire();
        if (workshop.timer.getStatus()!=Animation.Status.PAUSED) throw new AssertionError("unpaused job");
        workshop.answer(AccountPacket.command(1,"error","","","",""));
        if (checks.job!=null || workshop.timer.getStatus()!=Animation.Status.RUNNING) throw new AssertionError("stuck job");
        cancel.fire();
        workshop.answer(null);
        if (workshop.timer.getStatus()!=Animation.Status.STOPPED || !text(checks.job,"mode").equals("receipt"))
            throw new AssertionError("uncertain cancellation");
    }

    /** JADV-127. Complete only the active upload and drop callbacks after disposal. */
    private static void studio() {
        var callbacks=new ArrayList<Consumer<Struct>>();
        var studio=new StudioTools((req,accept)->callbacks.add(accept));
        var button=(Button)studio.form.lookup("#studioCompare");
        var adopt=(Button)studio.form.lookup("#studioAdopt");
        if (!adopt.isDisabled()) throw new AssertionError("unconfirmed adoption");
        studio.compare("a".repeat(2404));
        studio.compare("b");
        if (callbacks.size()!=1 || !button.isDisabled()) throw new AssertionError("overlapping upload");
        studio.endUpload();
        if (button.isDisabled()) throw new AssertionError("failed comparison remains blocked");
        studio.compare("c".repeat(2404));
        callbacks.getFirst().accept(data("message","Weiter"));
        if (callbacks.size()!=2) throw new AssertionError("abandoned comparison");
        callbacks.getLast().accept(data("message","Weiter"));
        if (callbacks.size()!=3) throw new AssertionError("missing chunk");
        callbacks.getLast().accept(data("message","Vergleich · Basis 1 · Änderungen []","compared",true));
        if (adopt.isDisabled()) throw new AssertionError("missing adoption");
        if (button.isDisabled()) throw new AssertionError("completed comparison remains blocked");
        button.fire(); // No package in the disposable profile.
        if (!adopt.isDisabled()) throw new AssertionError("adoption after local read failure");
        studio.compare("fresh");
        callbacks.getLast().accept(data("message","Vergleich · Basis 2 · Änderungen []","compared",true));
        if (adopt.isDisabled()) throw new AssertionError("fresh adoption missing");
        int before=callbacks.size();
        studio.compare("d".repeat(2404));
        if (callbacks.size()!=before+1) throw new AssertionError("missing replacement upload");
        if (!adopt.isDisabled()) throw new AssertionError("stale adoption");
        studio.discard();
        callbacks.getLast().accept(data("message","Weiter"));
        if (callbacks.size()!=before+1) throw new AssertionError("upload after closing");
    }
}
