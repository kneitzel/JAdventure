// JADV-44 · P21 · Validates the second window through a regular JavaFX shutdown.
package org.jadv.client;

import javafx.application.Platform;
import javafx.scene.control.MenuBar;
import javafx.stage.Window;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.concurrent.FutureTask;
import java.util.concurrent.TimeUnit;

/** Test-only wrapper of the unchanged packaged launcher. */
public final class PeerCheck {
    /** Entry point only. */
    private PeerCheck() {}

    /**
     * @param args ordinary launcher arguments
     */
    public static void main(String[] args) {
        System.out.println("peer start ns "+System.nanoTime());
        var signal=Path.of(System.getenv("JADV_TEST_FINISH"));
        var outcome=new FxFailure();
        Thread.ofPlatform().daemon().start(() -> {
            try {
                while (!Files.exists(signal)) Thread.sleep(100);
                System.out.println("peer signal ns "+System.nanoTime());
                var leave=new FutureTask<Void>(() -> {
                    System.out.println("peer FX ns "+System.nanoTime());
                    var window=Window.getWindows().getFirst();
                    System.out.println("peer showing "+window.isShowing()+" focused "+window.isFocused()
                            +" screens "+javafx.stage.Screen.getScreens().size());
                    var scene=window.getScene();
                    if (scene.lookup("#field")==null) throw new AssertionError("Peer left early");
                    ((MenuBar)scene.lookup("#gameMenu")).getMenus().getFirst().getItems().getFirst().fire();
                    if (scene.lookup("#join")==null) throw new AssertionError("Peer still playing");
                    System.out.println("peer profile ns "+System.nanoTime());
                    return null;
                });
                Platform.runLater(leave);
                leave.get(10,TimeUnit.SECONDS);
                // Settling must not depend on a display pulse from an occluded window.
                Thread.sleep(600);
                var close=new FutureTask<Void>(() -> {
                    Window.getWindows().getFirst().hide();
                    System.out.println("peer hidden ns "+System.nanoTime());
                    outcome.passed();
                    return null;
                });
                Platform.runLater(close);
                close.get(4,TimeUnit.SECONDS);
            } catch (Throwable failure) {
                outcome.stop(failure);
            }
        });
        Launcher.main(args);
        outcome.finish();
        System.out.println("peer exit ns "+System.nanoTime());
        System.out.println("OK: peer returned to profile selection");
    }
}
