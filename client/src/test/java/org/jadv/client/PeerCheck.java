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
        var signal=Path.of(System.getenv("JADV_TEST_FINISH"));
        var outcome=new FxFailure();
        Thread.ofPlatform().daemon().start(() -> {
            try {
                while (!Files.exists(signal)) Thread.sleep(100);
                var leave=new FutureTask<Void>(() -> {
                    var scene=Window.getWindows().getFirst().getScene();
                    if (scene.lookup("#field")==null) throw new AssertionError("Peer left early");
                    ((MenuBar)scene.lookup("#gameMenu")).getMenus().getFirst().getItems().getFirst().fire();
                    if (scene.lookup("#join")==null) throw new AssertionError("Peer still playing");
                    outcome.passed();
                    System.out.println("OK: peer returned to profile selection");
                    var settle=new javafx.animation.PauseTransition(javafx.util.Duration.millis(600));
                    settle.setOnFinished(event -> Window.getWindows().getFirst().hide());
                    settle.play();
                    return null;
                });
                Platform.runLater(leave);
                leave.get(10,TimeUnit.SECONDS);
            } catch (Throwable failure) {
                outcome.stop(failure);
            }
        });
        Launcher.main(args);
        outcome.finish();
    }
}
