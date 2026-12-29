package org.jadv.client.wizard.authoring;

import com.google.protobuf.Struct;
import java.io.IOException;
import java.util.Base64;
import java.util.List;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.atomic.AtomicBoolean;
import org.jadv.protocol.codec.AccountPacket;
import org.jadv.protocol.codec.Roster;
import org.junit.jupiter.api.Test;

import static org.jadv.protocol.extension.Wizard.*;
import static org.junit.jupiter.api.Assertions.*;

final class WizardWorldStudioTest {
    private static final String HEAD="a".repeat(64),OTHER="b".repeat(64);

    @Test void delayedAuthorityAndTransientConfirmationKeepTheirSeparateBoundaries() {
        var wire=new Wire();
        var allowed=new AtomicBoolean(true);
        var view=new WizardWorldSession(wire,allowed::get);
        view.open();
        wire.ready(status(HEAD));view.tick();
        view.rollback("1");
        assertEquals("rollback",text(wire.body,"mode"));
        wire.ready(preview());view.tick();
        assertTrue(view.canConfirm());
        view.confirm("token",OTHER,false);
        assertFalse(view.busy(),"a different base is not the inspected preview");
        view.confirm("token",HEAD,false);
        assertEquals("confirm",text(wire.body,"mode"));
        wire.error("Dienst nicht verfügbar.");view.tick();
        assertNotNull(view.preview());
        assertFalse(view.canConfirm(),"requires a current status after a transient failure");
        view.confirm("token",HEAD,false);
        assertFalse(view.busy());
        view.history(0);
        wire.ready(status(HEAD));view.tick();
        assertTrue(view.canConfirm());
        view.confirm("token",HEAD,false);
        assertTrue(view.confirming());
        allowed.set(false);
        wire.ready(data("mode","confirmed","release","11"));view.tick();
        assertNull(view.preview());
        assertEquals("",view.notice(),"a revoked visit exposes no late receipt");
        assertEquals("",view.active());
    }

    @Test void changedHeadAfterTransientRefusalRetiresOldConfirmation() {
        var wire=new Wire();
        var view=new WizardWorldSession(wire,()->true);
        view.open();wire.ready(status(HEAD));view.tick();
        view.rollback("1");wire.ready(preview());view.tick();
        view.confirm("token",HEAD,false);wire.error("Dienst nicht verfügbar.");view.tick();
        view.history(0);wire.ready(status(OTHER));view.tick();
        assertNull(view.preview());
        assertEquals(OTHER,view.active());
    }

    @Test void exactConflictBytesDistinguishMissingAndNullAndCheckSelectors() throws IOException {
        var missing=new WizardWorldExchange.ConflictValue("compare","0","base");
        assertTrue(missing.accept(value("0","base",0,false,0,new byte[0],"")));
        assertEquals("Feld fehlt",missing.value());
        var actualNull=new WizardWorldExchange.ConflictValue("compare","0","incoming");
        assertFalse(actualNull.accept(value("0","incoming",0,true,4,new byte[]{'n','u'},"2")));
        assertEquals(2,index(actualNull.request(),"offset"));
        assertThrows(IOException.class,()->actualNull.accept(value("1","incoming",2,true,4,new byte[]{'l','l'},"")));
        assertTrue(actualNull.accept(value("0","incoming",2,true,4,new byte[]{'l','l'},"")));
        assertEquals("null",actualNull.value());
    }

    @Test void downloadRequiresExactFileOffsetAndDigest() throws IOException {
        var download=new WizardWorldExchange.Download(data("key","export","base",HEAD,"files",1));
        var encoded=Base64.getEncoder().encodeToString(new byte[]{1,2});
        var wrong=data("mode","export-part","key","export","base",HEAD,"file",0,"path","Manifest.json",
                "size",2,"sha256",OTHER,"offset",0,"part",encoded,"next","");
        assertThrows(IOException.class,()->download.accept(wrong));
        assertFalse(download.complete());
        assertEquals(0,download.received());
    }

    private static Struct status(String head) {
        return data("mode","status","base",head,"revision","10","rows",List.of(),"next","");
    }

    private static Struct preview() {
        return data("mode","preview","preview","token","base",HEAD,"fingerprint",OTHER,"total",0,"removals",0,
                "yieldTotal",0,"itemTotal",0,"fightState","SKIPPED","fightTotal",0,"fightMessage","","rows",List.of(),"next","");
    }

    private static Struct value(String id,String side,int offset,boolean present,int size,byte[] part,String next) {
        return data("mode","compare-value","key","compare","id",id,"side",side,"offset",offset,
                "present",present,"size",size,"part",Base64.getEncoder().encodeToString(part),"next",next);
    }

    private static final class Wire implements StudioWorkbench.Wire {
        private Struct body;
        private CompletableFuture<AccountPacket> pending;
        @Override public CompletableFuture<AccountPacket> send(Struct body) {
            this.body=body;
            return pending=new CompletableFuture<>();
        }
        private void ready(Struct reply) { pending.complete(AccountPacket.command(0,"wizard","","","","").special(reply)); }
        private void error(String reason) {
            pending.complete(new AccountPacket(0,AccountPacket.VERSION,"error","","","","",reason,false,false,false,Roster.EMPTY,null,null));
        }
    }
}
